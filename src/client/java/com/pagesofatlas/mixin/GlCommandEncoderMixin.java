package com.pagesofatlas.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;

import com.mojang.renderpearl.backend.opengl.GlRenderPipeline;
import com.mojang.renderpearl.backend.opengl.GlProgram;

import com.pagesofatlas.PagesOfAtlasIrisSamplerBindings;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(
    targets =
        "com.mojang.renderpearl.backend.opengl.GlCommandEncoder"
)
public abstract class GlCommandEncoderMixin {

    @WrapOperation(
        method = "setupDraw",
        at = @At(
            value = "INVOKE",
            target =
                "Lcom/mojang/renderpearl/backend/opengl/GlRenderPipeline;program()Lcom/mojang/renderpearl/backend/opengl/GlProgram;"
        )
    )
    private GlProgram pagesofatlas$configureIrisPageSamplers(
        GlRenderPipeline pipeline,
        Operation<GlProgram> original
    ) {
        GlProgram program =
            original.call(pipeline);

        PagesOfAtlasIrisSamplerBindings.configure(
            pipeline,
            program
        );

        return program;
    }

    @Inject(
        method = "setupDraw",
        at = @At("RETURN")
    )
    private void pagesofatlas$validateIrisPageSamplers(
        CallbackInfo ci
    ) {
        PagesOfAtlasIrisSamplerBindings.validateBoundTextures();
    }
}
