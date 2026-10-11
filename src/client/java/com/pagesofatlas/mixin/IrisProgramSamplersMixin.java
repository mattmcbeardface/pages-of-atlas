package com.pagesofatlas.mixin;

import com.pagesofatlas.compat.PagesOfAtlasTextureUnits;
import com.pagesofatlas.PagesOfAtlasIrisSamplerRegistration;

import java.util.Set;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;

import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Iris dynamically assigns sampler texture units.
 *
 * Minecraft's Blaze3D pipeline independently assigns texture units
 * to PagesOfAtlas' u_BlockTex1/2/3 samplers. Without coordination,
 * those assignments can overlap Iris samplers such as gaux2,
 * gaux4, depthtex*, shadow textures, etc.
 *
 * Reserve nine fragment texture units inside Iris' allocator so Iris
 * cannot allocate unrelated shader-pack samplers into the units used
 * by PagesOfAtlas diffuse and PBR overflow-page textures.
 */
@Pseudo
@Mixin(
    targets =
        "net.irisshaders.iris.gl.program.ProgramSamplers$Builder",
    remap = false
)
public abstract class IrisProgramSamplersMixin {

    @Shadow
    public abstract void addExternalSampler(
        int textureUnit,
        String... names
    );

    /*
     * IMPORTANT:
     *
     * This handler MUST be static because the injection occurs at
     * HEAD of a constructor, before Object.<init>() has completed.
     *
     * Constructor:
     *   Builder(int program, Set<Integer> reservedTextureUnits)
     *
     * Local indices:
     *   0 = this
     *   1 = program
     *   2 = reservedTextureUnits
     */
    @ModifyVariable(
        method = "<init>",
        at = @At("HEAD"),
        argsOnly = true,
        index = 2,
        remap = false
    )
    private static Set<Integer>
        pagesofatlas$reservePageTextureUnits(
            Set<Integer> original
        ) {

        return PagesOfAtlasTextureUnits.reserve(
            original
        );
    }

    /**
     * Iris 1.11.7's RenderPearl bridge only recognizes its built-in sampler
     * names when it rebuilds a program's uniform table. Registering these as
     * external samplers makes their GLSL unit assignments part of the Iris
     * program itself, so newly compiled and replacement programs do not
     * inherit OpenGL's default sampler value of zero.
     */
    @Inject(
        method = "<init>",
        at = @At("RETURN"),
        remap = false
    )
    private void pagesofatlas$registerExternalPageSamplers(
        int program,
        Set<Integer> reservedTextureUnits,
        CallbackInfo ci
    ) {
        PagesOfAtlasIrisSamplerRegistration.register(
            PagesOfAtlasTextureUnits.maxUnits(),
            (textureUnit, samplerName) ->
                addExternalSampler(
                    textureUnit,
                    samplerName
                )
        );
    }
}
