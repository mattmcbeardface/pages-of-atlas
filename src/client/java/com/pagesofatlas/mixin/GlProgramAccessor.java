package com.pagesofatlas.mixin;

import com.mojang.renderpearl.backend.opengl.GlProgram;
import com.mojang.renderpearl.backend.opengl.Uniform;

import java.util.List;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(GlProgram.class)
public interface GlProgramAccessor {

    @Accessor("uniforms")
    List<Uniform> pagesofatlas$getUniforms();
}
