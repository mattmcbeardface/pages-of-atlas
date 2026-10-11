package com.pagesofatlas;

import com.mojang.renderpearl.api.pipeline.BindGroupLayout;
import com.mojang.renderpearl.api.pipeline.RenderPipeline;
import com.mojang.renderpearl.api.pipeline.ShaderType;
import com.mojang.renderpearl.api.pipeline.UniformType;
import com.mojang.renderpearl.backend.api.BackendRenderPipeline;

import it.unimi.dsi.fastutil.objects.Object2IntOpenHashMap;

import net.minecraft.resources.Identifier;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Preserves POA PBR samplers across RenderPearl's reflection boundary.
 *
 * <p>RenderPearl derives both its backend uniform list and its frontend
 * name-to-index map from the base Sodium shader's SPIR-V reflection. Iris
 * adds POA's PBR sampler uniforms later, so those declared bind-group entries
 * would otherwise be absent from both runtime tables. This bridge promotes
 * only the six declared PBR entries used by POA's virtual Sodium terrain
 * shader.</p>
 */
public final class PagesOfAtlasRenderPearlPipelineInterface {

    static final Identifier VIRTUAL_TERRAIN_SHADER =
        Identifier.fromNamespaceAndPath(
            "pagesofatlas",
            "blocks/block_layer_virtual"
        );

    public static final List<String> PBR_SAMPLERS =
        List.of(
            "u_BlockNormalTex1",
            "u_BlockSpecularTex1",
            "u_BlockNormalTex2",
            "u_BlockSpecularTex2",
            "u_BlockNormalTex3",
            "u_BlockSpecularTex3"
        );

    private PagesOfAtlasRenderPearlPipelineInterface() {}

    public static BackendRenderPipeline.CreateInfo promotePbrSamplers(
        RenderPipeline pipeline,
        BackendRenderPipeline.CreateInfo createInfo,
        Object2IntOpenHashMap<String> uniformIndices
    ) {
        if (
            createInfo == null
            || !isVirtualTerrainPipeline(pipeline)
        ) {
            return createInfo;
        }

        Map<String, BindGroupLayout.UniformDescription> declared =
            declaredUniforms(pipeline);

        int declaredPbrSamplers = 0;
        for (String name : PBR_SAMPLERS) {
            if (declared.containsKey(name)) {
                declaredPbrSamplers++;
            }
        }

        if (declaredPbrSamplers == 0) {
            return createInfo;
        }

        if (declaredPbrSamplers != PBR_SAMPLERS.size()) {
            throw new IllegalStateException(
                "POA virtual terrain pipeline declares only "
                    + declaredPbrSamplers
                    + " of "
                    + PBR_SAMPLERS.size()
                    + " required PBR samplers"
            );
        }

        List<BindGroupLayout.UniformDescription> uniforms =
            new ArrayList<>(createInfo.uniforms());
        Map<String, Integer> backendIndices = new HashMap<>();

        for (int index = 0; index < uniforms.size(); index++) {
            String name = uniforms.get(index).name();
            Integer previous = backendIndices.put(name, index);

            if (previous != null) {
                throw new IllegalStateException(
                    "Duplicate RenderPearl uniform "
                        + name
                        + " at indices "
                        + previous
                        + " and "
                        + index
                );
            }

            int frontendIndex =
                uniformIndices.getOrDefault(name, -1);

            if (frontendIndex != index) {
                throw new IllegalStateException(
                    "RenderPearl frontend/backend uniform index mismatch for "
                        + name
                        + ": frontend="
                        + frontendIndex
                        + ", backend="
                        + index
                );
            }
        }

        boolean changed = false;

        for (String name : PBR_SAMPLERS) {
            BindGroupLayout.UniformDescription description =
                declared.get(name);

            if (
                description.type()
                    != UniformType.COMBINED_IMAGE_SAMPLER
            ) {
                throw new IllegalStateException(
                    "POA PBR uniform "
                        + name
                        + " is not a combined image sampler"
                );
            }

            Integer backendIndex = backendIndices.get(name);
            int frontendIndex =
                uniformIndices.getOrDefault(name, -1);

            if (backendIndex != null) {
                if (frontendIndex != backendIndex) {
                    throw new IllegalStateException(
                        "RenderPearl frontend/backend PBR index mismatch for "
                            + name
                            + ": frontend="
                            + frontendIndex
                            + ", backend="
                            + backendIndex
                    );
                }

                continue;
            }

            if (frontendIndex >= 0) {
                throw new IllegalStateException(
                    "RenderPearl frontend exposes PBR uniform "
                        + name
                        + " without a backend slot"
                );
            }

            int index = uniforms.size();
            uniforms.add(description);
            uniformIndices.put(name, index);
            backendIndices.put(name, index);
            changed = true;
        }

        if (!changed) {
            return createInfo;
        }

        return new BackendRenderPipeline.CreateInfo(
            createInfo.name(),
            createInfo.shaders(),
            createInfo.vertexBuffers(),
            createInfo.attribBindings(),
            List.copyOf(uniforms),
            createInfo.pushConstantsSize(),
            createInfo.depthStencilState(),
            createInfo.polygonMode(),
            createInfo.cull(),
            createInfo.colorTargetStates(),
            createInfo.primitiveTopology()
        );
    }

    private static boolean isVirtualTerrainPipeline(
        RenderPipeline pipeline
    ) {
        return
            VIRTUAL_TERRAIN_SHADER.equals(
                pipeline.getShaders().get(ShaderType.VERTEX)
            )
            && VIRTUAL_TERRAIN_SHADER.equals(
                pipeline.getShaders().get(ShaderType.FRAGMENT)
            );
    }

    private static Map<String, BindGroupLayout.UniformDescription>
        declaredUniforms(RenderPipeline pipeline) {

        Map<String, BindGroupLayout.UniformDescription> result =
            new HashMap<>();

        for (
            BindGroupLayout.UniformDescription description :
            BindGroupLayout.flattenUniforms(
                pipeline.getBindGroupLayouts()
            )
        ) {
            BindGroupLayout.UniformDescription previous =
                result.putIfAbsent(
                    description.name(),
                    description
                );

            if (
                previous != null
                && !previous.equals(description)
            ) {
                throw new IllegalStateException(
                    "Conflicting RenderPearl declarations for uniform "
                        + description.name()
                );
            }
        }

        return result;
    }
}
