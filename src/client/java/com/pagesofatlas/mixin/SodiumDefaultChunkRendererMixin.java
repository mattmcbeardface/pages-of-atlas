package com.pagesofatlas.mixin;

import com.mojang.renderpearl.api.commands.RenderPass;
import com.mojang.renderpearl.api.textures.GpuSampler;
import com.mojang.renderpearl.api.textures.GpuTextureView;

import com.pagesofatlas.PagesOfAtlasPbrDemand;
import com.pagesofatlas.PagesOfAtlasPbrFallbackTextures;
import com.pagesofatlas.PagesOfAtlasPbrPages;
import com.pagesofatlas.PagesOfAtlasIrisSamplerBindings;
import com.pagesofatlas.PagesOfAtlasRegistry;

import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.AbstractTexture;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.client.renderer.texture.TextureManager;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;

import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

@Pseudo
@Mixin(
    targets =
        "net.caffeinemc.mods.sodium.client.render.chunk.DefaultChunkRenderer",
    remap = false
)
public abstract class SodiumDefaultChunkRendererMixin {

    /*
     * Sodium's second texture setUniform() invocation is u_BlockTex.
     *
     * Bind diffuse page zero normally, then expose POA diffuse
     * pages 1-3 plus their POA-owned PBR companions.
     */
    @Redirect(
        method = "render",
        at = @At(
            value = "INVOKE",
            target =
                "Lcom/mojang/renderpearl/api/commands/RenderPass;setUniform(Ljava/lang/String;Lcom/mojang/renderpearl/api/textures/GpuTextureView;Lcom/mojang/renderpearl/api/textures/GpuSampler;)V",
            ordinal = 1
        ),
        remap = false
    )
    private void pagesofatlas$bindBlockPages(
        RenderPass renderPass,
        String name,
        GpuTextureView pageZero,
        GpuSampler sampler
    ) {
        /*
         * Original Sodium block texture binding.
         */
        renderPass.setUniform(
            name,
            pageZero,
            sampler
        );

        var planOptional =
            PagesOfAtlasRegistry.plan(
                TextureAtlas.LOCATION_BLOCKS
            );

        if (planOptional.isEmpty()) {
            /*
             * True passthrough.
             *
             * The normal Sodium block texture was already bound
             * above. With no active POA split atlas, do not add any
             * POA sampler bindings to the render pass.
             */
            return;
        }

        var plan =
            planOptional.get();

        TextureManager textureManager =
            Minecraft.getInstance()
                .getTextureManager();

        /*
         * Diffuse physical pages.
         */
        pagesofatlas$bindPage(
            renderPass,
            textureManager,
            plan,
            1,
            "u_BlockTex1",
            pageZero,
            sampler
        );

        pagesofatlas$bindPage(
            renderPass,
            textureManager,
            plan,
            2,
            "u_BlockTex2",
            pageZero,
            sampler
        );

        pagesofatlas$bindPage(
            renderPass,
            textureManager,
            plan,
            3,
            "u_BlockTex3",
            pageZero,
            sampler
        );

        /*
         * =========================================================
         * DETERMINISTIC PBR PAGES 0-3
         * =========================================================
         *
         * Every physical POA diffuse page receives matching normal
         * and specular companions built from the SAME authoritative
         * placement map.
         *
         * We only REQUEST pages while Sodium's RenderPass is active.
         * The @RETURN injection below performs the actual builds
         * after RenderPass.close().
         */
        /*
         * Request deterministic full-resolution PBR companions.
         *
         * They are built after the active RenderPass closes.
         */
        /*
         * Stage expensive PBR construction across terrain renders.
         *
         * Request only the first physical page whose PBR companions
         * do not exist yet. The @RETURN injection will build that one
         * page after this RenderPass closes.
         *
         * Subsequent terrain renders progressively request the
         * remaining pages instead of constructing all four in one
         * enormous startup burst.
         */
        if (PagesOfAtlasPbrDemand.required()) {
            for (
                PagesOfAtlasRegistry.PagePlan pagePlan :
                plan.pages()
            ) {
                int page =
                    pagePlan.page();

                if (page <= 0) {
                    continue;
                }

                if (
                    PagesOfAtlasPbrPages.existingNormalPage(
                        page
                    ) == null
                    || PagesOfAtlasPbrPages.existingSpecularPage(
                        page
                    ) == null
                ) {
                    if (
                        PagesOfAtlasPbrPages.requestPage(
                            page
                        )
                    ) {
                        break;
                    }
                }
            }

            pagesofatlas$bindPbrPage(
                renderPass,
                1,
                "u_BlockNormalTex1",
                "u_BlockSpecularTex1",
                sampler,
                plan.pageCount() > 1
            );

            pagesofatlas$bindPbrPage(
                renderPass,
                2,
                "u_BlockNormalTex2",
                "u_BlockSpecularTex2",
                sampler,
                plan.pageCount() > 2
            );

            pagesofatlas$bindPbrPage(
                renderPass,
                3,
                "u_BlockNormalTex3",
                "u_BlockSpecularTex3",
                sampler,
                plan.pageCount() > 3
            );
        }
    }


    private static void pagesofatlas$bindPbrPage(
        RenderPass renderPass,
        int page,
        String normalSamplerName,
        String specularSamplerName,
        GpuSampler sampler,
        boolean pageExists
    ) {
        GpuTextureView normalFallback =
            PagesOfAtlasPbrFallbackTextures.normalView();

        GpuTextureView specularFallback =
            PagesOfAtlasPbrFallbackTextures.specularView();

        if (!pageExists) {
            renderPass.setUniform(
                normalSamplerName,
                normalFallback,
                sampler
            );

            renderPass.setUniform(
                specularSamplerName,
                specularFallback,
                sampler
            );

            PagesOfAtlasIrisSamplerBindings.expectTexture(
                normalSamplerName,
                normalFallback,
                page,
                "normal-fallback"
            );
            PagesOfAtlasIrisSamplerBindings.expectTexture(
                specularSamplerName,
                specularFallback,
                page,
                "specular-fallback"
            );

            return;
        }

        GpuTextureView normal =
            PagesOfAtlasPbrPages.existingNormalPage(
                page
            );

        GpuTextureView specular =
            PagesOfAtlasPbrPages.existingSpecularPage(
                page
            );

        GpuTextureView boundNormal =
            normal != null
                ? normal
                : normalFallback;
        GpuTextureView boundSpecular =
            specular != null
                ? specular
                : specularFallback;

        renderPass.setUniform(
            normalSamplerName,
            boundNormal,
            sampler
        );

        renderPass.setUniform(
            specularSamplerName,
            boundSpecular,
            sampler
        );

        PagesOfAtlasIrisSamplerBindings.expectTexture(
            normalSamplerName,
            boundNormal,
            page,
            normal != null ? "normal-page" : "normal-fallback"
        );
        PagesOfAtlasIrisSamplerBindings.expectTexture(
            specularSamplerName,
            boundSpecular,
            page,
            specular != null
                ? "specular-page"
                : "specular-fallback"
        );
    }

    private static void pagesofatlas$bindPage(
        RenderPass renderPass,
        TextureManager textureManager,
        PagesOfAtlasRegistry.AtlasPlan plan,
        int page,
        String samplerName,
        GpuTextureView fallback,
        GpuSampler sampler
    ) {
        if (page >= plan.pageCount()) {
            renderPass.setUniform(
                samplerName,
                fallback,
                sampler
            );

            PagesOfAtlasIrisSamplerBindings.expectTexture(
                samplerName,
                fallback,
                page,
                "diffuse-fallback"
            );

            return;
        }

        var pageOptional =
            plan.page(page);

        if (pageOptional.isEmpty()) {
            renderPass.setUniform(
                samplerName,
                fallback,
                sampler
            );

            PagesOfAtlasIrisSamplerBindings.expectTexture(
                samplerName,
                fallback,
                page,
                "diffuse-fallback"
            );

            return;
        }

        AbstractTexture texture =
            textureManager.getTexture(
                pageOptional.get()
                    .physicalAtlas()
            );

        if (
            texture == null
            || texture.getTextureView() == null
        ) {
            renderPass.setUniform(
                samplerName,
                fallback,
                sampler
            );

            PagesOfAtlasIrisSamplerBindings.expectTexture(
                samplerName,
                fallback,
                page,
                "diffuse-fallback"
            );

            return;
        }

        renderPass.setUniform(
            samplerName,
            texture.getTextureView(),
            sampler
        );

        PagesOfAtlasIrisSamplerBindings.expectTexture(
            samplerName,
            texture.getTextureView(),
            page,
            "diffuse-page"
        );
    }
}
