package com.pagesofatlas.mixin;

import com.mojang.renderpearl.api.pipeline.RenderPipeline;
import com.mojang.renderpearl.api.pipeline.ShaderSource;
import com.mojang.renderpearl.backend.api.BackendRenderPipeline;
import com.mojang.renderpearl.frontend.shaders.PipelineBuilder;

import com.pagesofatlas.PagesOfAtlasRenderPearlPipelineInterface;

import it.unimi.dsi.fastutil.objects.Object2IntOpenHashMap;
import it.unimi.dsi.fastutil.objects.ReferenceArrayList;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Adds Iris-late PBR samplers to RenderPearl's matching runtime tables. */
@Mixin(PipelineBuilder.class)
public abstract class PipelineBuilderMixin {

    @Inject(
        method = "generateBackendCreateInfo",
        at = @At("RETURN"),
        cancellable = true
    )
    private void pagesofatlas$promotePbrSamplerInterface(
        RenderPipeline pipeline,
        ShaderSource shaderSource,
        ReferenceArrayList<BackendRenderPipeline.CreateInfo.Shader> shaders,
        Object2IntOpenHashMap<String> uniformIndices,
        CallbackInfoReturnable<BackendRenderPipeline.CreateInfo> cir
    ) {
        cir.setReturnValue(
            PagesOfAtlasRenderPearlPipelineInterface.promotePbrSamplers(
                pipeline,
                cir.getReturnValue(),
                uniformIndices
            )
        );
    }
}
