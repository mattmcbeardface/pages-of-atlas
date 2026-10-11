package com.pagesofatlas;

import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.renderpearl.api.GpuFormat;
import com.mojang.renderpearl.api.commands.RenderPass;
import com.mojang.renderpearl.api.device.DeviceFeatures;
import com.mojang.renderpearl.api.device.DeviceInfo;
import com.mojang.renderpearl.api.device.DeviceLimits;
import com.mojang.renderpearl.api.device.DeviceType;
import com.mojang.renderpearl.api.device.GpuDevice;
import com.mojang.renderpearl.api.device.HintsAndWorkarounds;
import com.mojang.renderpearl.api.pipeline.BindGroupLayout;
import com.mojang.renderpearl.api.pipeline.PrimitiveTopology;
import com.mojang.renderpearl.api.pipeline.RenderPipeline;
import com.mojang.renderpearl.api.pipeline.UniformType;
import com.mojang.renderpearl.api.textures.GpuSampler;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import com.mojang.renderpearl.backend.api.BackendRenderPipeline;
import com.mojang.renderpearl.backend.api.GpuDeviceBackend;
import com.mojang.renderpearl.backend.api.RenderPassBackend;
import com.mojang.renderpearl.backend.opengl.Uniform;
import com.mojang.renderpearl.frontend.FrontendRenderPass;
import com.mojang.renderpearl.frontend.FrontendRenderPipeline;
import com.mojang.renderpearl.util.TextureViewAndSampler;

import it.unimi.dsi.fastutil.objects.Object2IntOpenHashMap;

import net.minecraft.resources.Identifier;

import java.nio.ByteBuffer;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;

public final class PagesOfAtlasPbrPolicyTest {

    private PagesOfAtlasPbrPolicyTest() {}

    public static void main(String[] args) {
        verifyNativeImageNeutralNormalBytes();
        verifyDefaults();
        verifyLabPbrMipBlending();
        verifyGeneratedMipContentsAndLevels();
        verifySamplerAssignments();
        verifyIrisExternalSamplerRegistration();
        verifyRuntimeSamplerBindingRepair();
        verifyRenderPearlPipelineInterfacePromotion();
        verifyFrontendTextureViewDelivery();
        verifyMipGeometry();
        verifyTextureCreationContract();
        verifyPbrShaderSamplingTransforms();

        System.out.println(
            "PagesOfAtlasPbrPolicyTest: all checks passed"
        );
    }

    private static void verifyNativeImageNeutralNormalBytes() {
        try (NativeImage image = new NativeImage(1, 1, false)) {
            image.fillRect(
                0,
                0,
                1,
                1,
                PagesOfAtlasPbrPolicy.NEUTRAL_NORMAL_ARGB
            );

            expectEquals(
                "NativeImage public ARGB round trip",
                0xFF7F7FFF,
                image.getPixel(0, 0)
            );

            ByteBuffer bytes = image.getPixelBytes();
            expectEquals("stored red", 127, bytes.get(0) & 0xFF);
            expectEquals("stored green", 127, bytes.get(1) & 0xFF);
            expectEquals("stored blue", 255, bytes.get(2) & 0xFF);
            expectEquals("stored alpha", 255, bytes.get(3) & 0xFF);
        }
    }

    private static void verifyDefaults() {
        expectEquals(
            "neutral normal ARGB",
            0xFF7F7FFF,
            PagesOfAtlasPbrPolicy.NEUTRAL_NORMAL_ARGB
        );
        expectEquals(
            "Iris default specular",
            0,
            PagesOfAtlasPbrPolicy.DEFAULT_SPECULAR_ARGB
        );
    }

    private static void verifyLabPbrMipBlending() {
        expectEquals(
            "normal channels and POM alpha use linear average",
            0x60708090,
            PagesOfAtlasPbrPolicy.blendNormalArgb(
                0x00102030,
                0x40506070,
                0x8090A0B0,
                0xC0D0E0F0
            )
        );

        int specular =
            PagesOfAtlasPbrPolicy.blendSpecularArgb(
                0xFF10E63F,
                0x0014E740,
                0x0018C841,
                0x001CC842
            );

        expectEquals(
            "specular red remains linear",
            0x0016C83F,
            specular
        );
    }

    private static void verifySamplerAssignments() {
        for (
            int index = 0;
            index < PagesOfAtlasPbrPolicy.OVERFLOW_SAMPLERS.length;
            index++
        ) {
            expectEquals(
                "sampler offset "
                    + PagesOfAtlasPbrPolicy.OVERFLOW_SAMPLERS[index],
                9 - index,
                PagesOfAtlasPbrPolicy.samplerOffset(
                    PagesOfAtlasPbrPolicy.OVERFLOW_SAMPLERS[index]
                )
            );
        }

        expectEquals(
            "unknown sampler",
            -1,
            PagesOfAtlasPbrPolicy.samplerOffset("normals")
        );
    }

    private static void verifyIrisExternalSamplerRegistration() {
        Map<String, Integer> registrations = new HashMap<>();

        PagesOfAtlasIrisSamplerRegistration.register(
            32,
            (textureUnit, samplerName) -> {
                Integer previous = registrations.put(
                    samplerName,
                    textureUnit
                );

                if (previous != null) {
                    throw new AssertionError(
                        "duplicate Iris external sampler registration: "
                            + samplerName
                    );
                }
            }
        );

        expectEquals(
            "registered Iris sampler count",
            9,
            registrations.size()
        );
        expectEquals(
            "Iris normal page 1 unit",
            23,
            registrations.get("u_BlockNormalTex1")
        );
        expectEquals(
            "Iris specular page 3 unit",
            28,
            registrations.get("u_BlockSpecularTex3")
        );
        expectEquals(
            "Iris diffuse page 3 unit",
            31,
            registrations.get("u_BlockTex3")
        );
    }

    private static void verifyRuntimeSamplerBindingRepair() {
        List<String> descriptions = new ArrayList<>();
        descriptions.add("u_BlockTex");
        descriptions.addAll(
            Arrays.asList(PagesOfAtlasPbrPolicy.OVERFLOW_SAMPLERS)
        );
        descriptions.add("u_Globals");

        List<Uniform> uniforms = new ArrayList<>();
        for (int index = 0; index < descriptions.size(); index++) {
            uniforms.add(null);
        }

        Map<String, Integer> locations = new HashMap<>();
        for (
            int index = 0;
            index < PagesOfAtlasPbrPolicy.OVERFLOW_SAMPLERS.length;
            index++
        ) {
            locations.put(
                PagesOfAtlasPbrPolicy.OVERFLOW_SAMPLERS[index],
                48 + index
            );
        }

        Map<Integer, Integer> assignedUnits = new HashMap<>();
        PagesOfAtlasIrisSamplerBindings.BindingRepair repair =
            PagesOfAtlasIrisSamplerBindings.repairBindings(
                descriptions,
                uniforms,
                813,
                32,
                new PagesOfAtlasIrisSamplerBindings.UniformAccess() {
                    @Override
                    public int location(int programId, String name) {
                        expectEquals("active Iris program", 813, programId);
                        return locations.getOrDefault(name, -1);
                    }

                    @Override
                    public void assign(
                        int location,
                        int textureUnit
                    ) {
                        assignedUnits.put(location, textureUnit);
                    }
                }
            );

        expectEquals("active GLSL sampler count", 9, repair.active());
        expectEquals("assigned GLSL sampler count", 9, repair.assigned());
        expectEquals(
            "attached RenderPearl sampler count",
            9,
            repair.attached()
        );
        expectEquals(
            "missing RenderPearl sampler count",
            0,
            repair.missingLayout().size()
        );

        expectEquals(
            "normal page 1 GLSL assignment",
            23,
            assignedUnits.get(48)
        );
        expectEquals(
            "specular page 3 GLSL assignment",
            28,
            assignedUnits.get(53)
        );

        assertSamplerBinding(
            descriptions,
            uniforms,
            "u_BlockNormalTex1",
            23
        );
        assertSamplerBinding(
            descriptions,
            uniforms,
            "u_BlockSpecularTex3",
            28
        );
        assertSamplerBinding(
            descriptions,
            uniforms,
            "u_BlockTex3",
            31
        );

        PagesOfAtlasIrisSamplerBindings.BindingRepair stableRepair =
            PagesOfAtlasIrisSamplerBindings.repairBindings(
                descriptions,
                uniforms,
                813,
                32,
                new PagesOfAtlasIrisSamplerBindings.UniformAccess() {
                    @Override
                    public int location(int programId, String name) {
                        throw new AssertionError(
                            "stable RenderPearl binding queried GLSL location for "
                                + name
                        );
                    }

                    @Override
                    public void assign(
                        int location,
                        int textureUnit
                    ) {
                        throw new AssertionError(
                            "stable RenderPearl binding rewrote a GLSL sampler"
                        );
                    }
                }
            );

        expectEquals(
            "stable active sampler count",
            9,
            stableRepair.active()
        );
        expectEquals(
            "stable GLSL rewrite count",
            0,
            stableRepair.assigned()
        );
        expectEquals(
            "stable RenderPearl sampler count",
            9,
            stableRepair.attached()
        );
    }

    private static void assertSamplerBinding(
        List<String> descriptions,
        List<Uniform> uniforms,
        String name,
        int expectedUnit
    ) {
        Uniform uniform = uniforms.get(descriptions.indexOf(name));

        if (!(uniform instanceof Uniform.Sampler sampler)) {
            throw new AssertionError(
                name + " did not receive a RenderPearl sampler binding"
            );
        }

        expectEquals(
            name + " RenderPearl texture unit",
            expectedUnit,
            sampler.samplerIndex()
        );
    }

    private static void verifyRenderPearlPipelineInterfacePromotion() {
        RenderPipeline pipeline = virtualTerrainPipeline();
        BackendRenderPipeline.CreateInfo reflected =
            reflectedDiffuseCreateInfo();
        Object2IntOpenHashMap<String> indices =
            reflectedDiffuseIndices();

        BackendRenderPipeline.CreateInfo promoted =
            PagesOfAtlasRenderPearlPipelineInterface
                .promotePbrSamplers(
                    pipeline,
                    reflected,
                    indices
                );

        expectEquals(
            "reflected diffuse ordering remains first",
            0,
            indices.getInt("u_BlockTex1")
        );
        expectEquals(
            "last reflected diffuse ordering remains unchanged",
            2,
            indices.getInt("u_BlockTex3")
        );
        expectEquals(
            "six PBR descriptors appended",
            9,
            promoted.uniforms().size()
        );

        for (
            int offset = 0;
            offset
                < PagesOfAtlasRenderPearlPipelineInterface
                    .PBR_SAMPLERS.size();
            offset++
        ) {
            String name =
                PagesOfAtlasRenderPearlPipelineInterface
                    .PBR_SAMPLERS.get(offset);
            int expectedIndex = 3 + offset;

            expectEquals(
                name + " frontend index",
                expectedIndex,
                indices.getInt(name)
            );

            if (
                !promoted.uniforms()
                    .get(expectedIndex)
                    .name()
                    .equals(name)
            ) {
                throw new AssertionError(
                    name + " backend slot did not match frontend index"
                );
            }
        }

        BackendRenderPipeline.CreateInfo repeated =
            PagesOfAtlasRenderPearlPipelineInterface
                .promotePbrSamplers(
                    pipeline,
                    promoted,
                    indices
                );

        if (repeated != promoted) {
            throw new AssertionError(
                "repeated pipeline promotion was not idempotent"
            );
        }
        expectEquals(
            "repeated promotion does not duplicate descriptors",
            9,
            repeated.uniforms().size()
        );

        Object2IntOpenHashMap<String> reloadIndices =
            reflectedDiffuseIndices();
        BackendRenderPipeline.CreateInfo reloaded =
            PagesOfAtlasRenderPearlPipelineInterface
                .promotePbrSamplers(
                    virtualTerrainPipeline(),
                    reflectedDiffuseCreateInfo(),
                    reloadIndices
                );

        expectEquals(
            "resource reload reproduces complete interface",
            promoted.uniforms().size(),
            reloaded.uniforms().size()
        );
        for (
            String name :
            PagesOfAtlasRenderPearlPipelineInterface.PBR_SAMPLERS
        ) {
            expectEquals(
                name + " resource-reload index",
                indices.getInt(name),
                reloadIndices.getInt(name)
            );
        }

        Object2IntOpenHashMap<String> unrelatedIndices =
            reflectedDiffuseIndices();
        BackendRenderPipeline.CreateInfo unrelatedInfo =
            reflectedDiffuseCreateInfo();
        RenderPipeline unrelated =
            RenderPipeline.builder()
                .withLocation(
                    Identifier.fromNamespaceAndPath(
                        "pagesofatlas",
                        "renderpearl_unrelated_test"
                    )
                )
                .withVertexShader(
                    Identifier.fromNamespaceAndPath(
                        "pagesofatlas",
                        "blocks/block_layer_opaque"
                    )
                )
                .withFragmentShader(
                    Identifier.fromNamespaceAndPath(
                        "pagesofatlas",
                        "blocks/block_layer_opaque"
                    )
                )
                .withBindGroupLayout(poaTerrainBindGroup())
                .withPrimitiveTopology(PrimitiveTopology.TRIANGLES)
                .build();

        BackendRenderPipeline.CreateInfo unchanged =
            PagesOfAtlasRenderPearlPipelineInterface
                .promotePbrSamplers(
                    unrelated,
                    unrelatedInfo,
                    unrelatedIndices
                );

        if (unchanged != unrelatedInfo) {
            throw new AssertionError(
                "non-virtual pipeline interface was modified"
            );
        }
        expectEquals(
            "non-virtual pipeline retains reflected descriptor count",
            3,
            unrelatedIndices.size()
        );
    }

    private static void verifyFrontendTextureViewDelivery() {
        RenderPipeline sourcePipeline = virtualTerrainPipeline();
        Object2IntOpenHashMap<String> indices =
            reflectedDiffuseIndices();
        BackendRenderPipeline.CreateInfo promoted =
            PagesOfAtlasRenderPearlPipelineInterface
                .promotePbrSamplers(
                    sourcePipeline,
                    reflectedDiffuseCreateInfo(),
                    indices
                );

        List<String> allSamplers = new ArrayList<>();
        allSamplers.add("u_BlockTex1");
        allSamplers.add("u_BlockTex2");
        allSamplers.add("u_BlockTex3");
        allSamplers.addAll(
            PagesOfAtlasRenderPearlPipelineInterface.PBR_SAMPLERS
        );

        DeliveryHarness enabled =
            new DeliveryHarness(
                indices,
                BindGroupLayout.flattenUniforms(
                    sourcePipeline.getBindGroupLayouts()
                )
            );
        GpuSampler sampler = samplerProxy();
        Map<String, GpuTextureView> expectedViews = new HashMap<>();

        for (String name : allSamplers) {
            GpuTextureView view = textureViewProxy(name);
            expectedViews.put(name, view);
            enabled.pass.setUniform(name, view, sampler);
        }

        expectEquals(
            "diffuse and PBR textures delivered to backend",
            9,
            enabled.attachments.size()
        );
        for (String name : allSamplers) {
            enabled.expectAttachment(
                name,
                expectedViews.get(name),
                sampler
            );
        }

        GpuTextureView fallback =
            textureViewProxy("normal-page-1-fallback");
        GpuTextureView physical =
            textureViewProxy("normal-page-1-physical");
        enabled.pass.setUniform(
            "u_BlockNormalTex1",
            fallback,
            sampler
        );
        enabled.pass.setUniform(
            "u_BlockNormalTex1",
            physical,
            sampler
        );
        enabled.expectAttachment(
            "u_BlockNormalTex1",
            physical,
            sampler
        );

        DeliveryHarness disabled =
            new DeliveryHarness(
                indices,
                BindGroupLayout.flattenUniforms(
                    sourcePipeline.getBindGroupLayouts()
                )
            );
        for (String name : List.of(
            "u_BlockTex1",
            "u_BlockTex2",
            "u_BlockTex3"
        )) {
            disabled.pass.setUniform(
                name,
                textureViewProxy(name + "-pbr-disabled"),
                sampler
            );
        }

        expectEquals(
            "PBR-disabled pass delivers diffuse textures only",
            3,
            disabled.attachments.size()
        );
        for (
            String name :
            PagesOfAtlasRenderPearlPipelineInterface.PBR_SAMPLERS
        ) {
            if (
                disabled.attachments.containsKey(
                    indices.getInt(name)
                )
            ) {
                throw new AssertionError(
                    "PBR-disabled pass delivered " + name
                );
            }
        }

        Object2IntOpenHashMap<String> reloadIndices =
            reflectedDiffuseIndices();
        BackendRenderPipeline.CreateInfo reloadInfo =
            PagesOfAtlasRenderPearlPipelineInterface
                .promotePbrSamplers(
                    virtualTerrainPipeline(),
                    reflectedDiffuseCreateInfo(),
                    reloadIndices
                );
        DeliveryHarness reloaded =
            new DeliveryHarness(
                reloadIndices,
                BindGroupLayout.flattenUniforms(
                    virtualTerrainPipeline().getBindGroupLayouts()
                )
            );

        for (String name : allSamplers) {
            reloaded.pass.setUniform(
                name,
                textureViewProxy(name + "-reload"),
                sampler
            );
        }

        expectEquals(
            "resource-reloaded pass delivers complete interface",
            reloadInfo.uniforms().size(),
            reloaded.attachments.size()
        );
    }

    private static RenderPipeline virtualTerrainPipeline() {
        return RenderPipeline.builder()
            .withLocation(
                Identifier.fromNamespaceAndPath(
                    "pagesofatlas",
                    "renderpearl_virtual_test"
                )
            )
            .withVertexShader(
                PagesOfAtlasRenderPearlPipelineInterface
                    .VIRTUAL_TERRAIN_SHADER
            )
            .withFragmentShader(
                PagesOfAtlasRenderPearlPipelineInterface
                    .VIRTUAL_TERRAIN_SHADER
            )
            .withBindGroupLayout(poaTerrainBindGroup())
            .withPrimitiveTopology(PrimitiveTopology.TRIANGLES)
            .build();
    }

    private static BindGroupLayout poaTerrainBindGroup() {
        BindGroupLayout.Builder builder =
            BindGroupLayout.builder()
                .withUniform(
                    "u_BlockTex1",
                    UniformType.COMBINED_IMAGE_SAMPLER
                )
                .withUniform(
                    "u_BlockTex2",
                    UniformType.COMBINED_IMAGE_SAMPLER
                )
                .withUniform(
                    "u_BlockTex3",
                    UniformType.COMBINED_IMAGE_SAMPLER
                );

        for (
            String name :
            PagesOfAtlasRenderPearlPipelineInterface.PBR_SAMPLERS
        ) {
            builder.withUniform(
                name,
                UniformType.COMBINED_IMAGE_SAMPLER
            );
        }

        return builder.build();
    }

    private static BackendRenderPipeline.CreateInfo
        reflectedDiffuseCreateInfo() {

        return new BackendRenderPipeline.CreateInfo(
            "poa-renderpearl-test",
            List.of(),
            List.of(),
            List.of(),
            List.of(
                samplerDescription("u_BlockTex1"),
                samplerDescription("u_BlockTex2"),
                samplerDescription("u_BlockTex3")
            ),
            0,
            null,
            null,
            false,
            List.of(),
            null
        );
    }

    private static Object2IntOpenHashMap<String>
        reflectedDiffuseIndices() {

        Object2IntOpenHashMap<String> indices =
            new Object2IntOpenHashMap<>();
        indices.put("u_BlockTex1", 0);
        indices.put("u_BlockTex2", 1);
        indices.put("u_BlockTex3", 2);
        return indices;
    }

    private static BindGroupLayout.UniformDescription
        samplerDescription(String name) {

        return new BindGroupLayout.UniformDescription(
            name,
            UniformType.COMBINED_IMAGE_SAMPLER
        );
    }

    private static GpuTextureView textureViewProxy(String label) {
        return (GpuTextureView)Proxy.newProxyInstance(
            PagesOfAtlasPbrPolicyTest.class.getClassLoader(),
            new Class<?>[] {GpuTextureView.class},
            (proxy, method, arguments) -> switch (method.getName()) {
                case "isClosed" -> false;
                case "baseMipLevel" -> 0;
                case "mipLevels" -> 4;
                case "getWidth", "getHeight" -> 16_384;
                case "close" -> null;
                case "toString" -> label;
                default -> throw new AssertionError(
                    "Unexpected GpuTextureView call: " + method
                );
            }
        );
    }

    private static GpuSampler samplerProxy() {
        return (GpuSampler)Proxy.newProxyInstance(
            PagesOfAtlasPbrPolicyTest.class.getClassLoader(),
            new Class<?>[] {GpuSampler.class},
            (proxy, method, arguments) -> switch (method.getName()) {
                case "isClosed" -> false;
                case "close" -> null;
                case "toString" -> "poa-test-sampler";
                default -> throw new AssertionError(
                    "Unexpected GpuSampler call: " + method
                );
            }
        );
    }

    private static final class DeliveryHarness {
        private final Map<Integer, Object> attachments =
            new HashMap<>();
        private final Object2IntOpenHashMap<String> indices;
        private final FrontendRenderPass pass;

        private DeliveryHarness(
            Object2IntOpenHashMap<String> indices,
            List<BindGroupLayout.UniformDescription> declaredUniforms
        ) {
            this.indices = new Object2IntOpenHashMap<>(indices);

            RenderPassBackend backend =
                (RenderPassBackend)Proxy.newProxyInstance(
                    PagesOfAtlasPbrPolicyTest.class.getClassLoader(),
                    new Class<?>[] {RenderPassBackend.class},
                    (proxy, method, arguments) -> {
                        if (method.getName().equals("setPipeline")) {
                            return null;
                        }
                        if (method.getName().equals("setUniform")) {
                            attachments.put(
                                (Integer)arguments[0],
                                arguments[1]
                            );
                            return null;
                        }

                        throw new AssertionError(
                            "Unexpected RenderPassBackend call: "
                                + method
                        );
                    }
                );

            GpuDeviceBackend device =
                (GpuDeviceBackend)Proxy.newProxyInstance(
                    PagesOfAtlasPbrPolicyTest.class.getClassLoader(),
                    new Class<?>[] {GpuDeviceBackend.class},
                    (proxy, method, arguments) -> {
                        if (method.getName().equals("getDeviceInfo")) {
                            return testDeviceInfo();
                        }

                        throw new AssertionError(
                            "Unexpected GpuDeviceBackend call: "
                                + method
                        );
                    }
                );

            BackendRenderPipeline backendPipeline =
                (BackendRenderPipeline)Proxy.newProxyInstance(
                    PagesOfAtlasPbrPolicyTest.class.getClassLoader(),
                    new Class<?>[] {BackendRenderPipeline.class},
                    (proxy, method, arguments) -> switch (
                        method.getName()
                    ) {
                        case "isClosed" -> false;
                        case "close" -> null;
                        default -> throw new AssertionError(
                            "Unexpected BackendRenderPipeline call: "
                                + method
                        );
                    }
                );

            FrontendRenderPipeline pipeline =
                new FrontendRenderPipeline(
                    "poa-delivery-test",
                    backendPipeline,
                    List.of(),
                    this.indices,
                    declaredUniforms,
                    List.of(),
                    false,
                    0
                );

            this.pass =
                new FrontendRenderPass(
                    backend,
                    device,
                    List.of(),
                    false,
                    () -> {},
                    new RenderPass.RenderArea(0, 0, 1, 1)
                );
            this.pass.setPipeline(pipeline);
        }

        private void expectAttachment(
            String name,
            GpuTextureView expectedView,
            GpuSampler expectedSampler
        ) {
            Object attachment =
                this.attachments.get(
                    this.indices.getInt(name)
                );

            if (
                !(attachment
                    instanceof TextureViewAndSampler texture)
            ) {
                throw new AssertionError(
                    name
                        + " did not reach RenderPassBackend as a texture attachment"
                );
            }

            if (texture.view() != expectedView) {
                throw new AssertionError(
                    name + " delivered the wrong physical texture view"
                );
            }
            if (texture.sampler() != expectedSampler) {
                throw new AssertionError(
                    name + " delivered the wrong sampler"
                );
            }
        }
    }

    private static DeviceInfo testDeviceInfo() {
        return new DeviceInfo(
            "poa-test-device",
            "poa",
            "test",
            false,
            "recording",
            1.0F,
            new DeviceLimits(16, 256, 32_768, Long.MAX_VALUE, 1, 8, 1),
            new DeviceFeatures(
                false,
                true,
                false,
                false,
                false,
                false,
                false,
                false
            ),
            Set.of(),
            new HintsAndWorkarounds(false, false, false, false),
            DeviceType.OTHER
        );
    }

    private static void verifyGeneratedMipContentsAndLevels() {
        NativeImage base = new NativeImage(4, 4, false);
        NativeImage[] mips = null;

        try {
            base.fillRect(0, 0, 4, 4, 0xFF10E63F);
            base.setPixel(1, 0, 0x0014E740);
            base.setPixel(0, 1, 0x0018C841);
            base.setPixel(1, 1, 0x001CC842);

            mips = PagesOfAtlasPbrMipmaps.generate(
                base,
                2,
                PagesOfAtlasPbrSourceResolver.Type.SPECULAR
            );

            expectEquals("mip level count", 3, mips.length);
            expectEquals("mip 1 width", 2, mips[1].getWidth());
            expectEquals("mip 2 width", 1, mips[2].getWidth());
            expectEquals(
                "generated LabPBR specular mip pixel",
                0x0016C83F,
                mips[1].getPixel(0, 0)
            );
        } finally {
            PagesOfAtlasPbrMipmaps.close(mips);
        }
    }

    private static void verifyPbrShaderSamplingTransforms() {
        try {
            Class<?> patcher = Class.forName(
                "com.pagesofatlas.mixin.IrisTransformPatcherMixin"
            );
            Method replace = patcher.getDeclaredMethod(
                "pagesofatlas$replacePbrTextureCalls",
                String.class
            );
            replace.setAccessible(true);

            String source = """
                vec4 a = textureGrad(normals, uv + offset, dx, dy);
                vec4 b = textureLod(normals, uv + offset, lod);
                vec4 c = textureGrad(specular, uv + offset, dx, dy);
                vec4 d = texture2DLod(specular, uv + offset, lod);
                """;
            String transformed =
                (String)replace.invoke(null, source);

            expectContains(
                "normal gradient sampling",
                transformed,
                "pagesofatlas_normalTextureGrad( uv + offset, dx, dy)"
            );
            expectContains(
                "normal explicit LOD sampling",
                transformed,
                "pagesofatlas_normalTextureLod( uv + offset, lod)"
            );
            expectContains(
                "specular gradient sampling",
                transformed,
                "pagesofatlas_specularTextureGrad( uv + offset, dx, dy)"
            );
            expectContains(
                "specular explicit LOD sampling",
                transformed,
                "pagesofatlas_specularTextureLod( uv + offset, lod)"
            );

            Method pomSwitch = patcher.getDeclaredMethod(
                "pagesofatlas$routePomSwitchDiffuse",
                String.class,
                String.class
            );
            pomSwitch.setAccessible(true);

            String pomSource = """
                vec4 texture2D_POMSwitch(sampler2D tex, vec2 uv, vec4 dcdxdcdy, bool ifPOM, float LOD) {
                    return texture2D(tex, uv);
                }
                vec4 n = texture2D_POMSwitch(normals, uv + offset, deriv, pom, lod);
                vec4 s = texture2D_POMSwitch(specular, uv + offset, deriv, pom, lod);
                """;
            String pomTransformed =
                (String)pomSwitch.invoke(null, pomSource, "gtexture");

            expectContains(
                "POM height samples retain gradients",
                pomTransformed,
                "return pagesofatlas_normalTextureGrad(uv, dcdxdcdy.xy, dcdxdcdy.zw);"
            );
            expectContains(
                "non-POM normal samples retain explicit LOD",
                pomTransformed,
                "return pagesofatlas_normalTextureLod(uv, LOD);"
            );
            expectContains(
                "POM specular samples retain gradients",
                pomTransformed,
                "return pagesofatlas_specularTextureGrad(uv, dcdxdcdy.xy, dcdxdcdy.zw);"
            );
        } catch (ReflectiveOperationException failure) {
            throw new AssertionError(
                "Could not exercise PBR shader transformer",
                failure
            );
        }
    }

    private static void verifyTextureCreationContract() {
        AtomicReference<Object[]> invocation =
            new AtomicReference<>();

        GpuDevice recordingDevice =
            (GpuDevice)Proxy.newProxyInstance(
                PagesOfAtlasPbrPolicyTest.class.getClassLoader(),
                new Class<?>[] {GpuDevice.class},
                (proxy, method, arguments) -> {
                    if (method.getName().equals("createTexture")) {
                        invocation.set(arguments.clone());
                        return null;
                    }

                    throw new AssertionError(
                        "Unexpected GpuDevice call: " + method
                    );
                }
            );

        PagesOfAtlasTextureAllocation.createRgba8Texture2d(
            recordingDevice,
            () -> "contract-test",
            15,
            16_384,
            8_192,
            3
        );

        Object[] arguments = invocation.get();
        if (arguments == null) {
            throw new AssertionError(
                "2D allocation did not call GpuDevice.createTexture"
            );
        }

        expectEquals("createTexture argument count", 7, arguments.length);
        expectEquals("texture usage", 15, (Integer)arguments[1]);
        if (arguments[2] != GpuFormat.RGBA8_UNORM) {
            throw new AssertionError(
                "createTexture format was not RGBA8_UNORM"
            );
        }
        expectEquals("texture width", 16_384, (Integer)arguments[3]);
        expectEquals("texture height", 8_192, (Integer)arguments[4]);
        expectEquals(
            "ordinary 2D depth/layer count",
            1,
            (Integer)arguments[5]
        );
        expectEquals(
            "mip-level count includes level zero",
            4,
            (Integer)arguments[6]
        );

        expectIllegalArgument(
            "invalid excessive mip chain",
            () ->
                PagesOfAtlasTextureAllocation.createRgba8Texture2d(
                    recordingDevice,
                    () -> "invalid-contract-test",
                    15,
                    2,
                    2,
                    2
                )
        );
    }

    private static void verifyMipGeometry() {
        expectEquals(
            "full-resolution page mip 0",
            16_384,
            PagesOfAtlasPbrPolicy.mipDimension(16_384, 0)
        );
        expectEquals(
            "full-resolution page mip 3",
            2_048,
            PagesOfAtlasPbrPolicy.mipDimension(16_384, 3)
        );
        expectEquals(
            "small dimensions clamp to one",
            1,
            PagesOfAtlasPbrPolicy.mipDimension(1, 3)
        );
    }

    private static void expectEquals(
        String description,
        int expected,
        int actual
    ) {
        if (expected != actual) {
            throw new AssertionError(
                description
                    + ": expected 0x"
                    + Integer.toHexString(expected)
                    + " but got 0x"
                    + Integer.toHexString(actual)
            );
        }
    }

    private static void expectContains(
        String description,
        String value,
        String expectedFragment
    ) {
        if (!value.contains(expectedFragment)) {
            throw new AssertionError(
                description
                    + ": missing `"
                    + expectedFragment
                    + "` in `"
                    + value
                    + "`"
            );
        }
    }

    private static void expectIllegalArgument(
        String description,
        Runnable operation
    ) {
        try {
            operation.run();
        } catch (IllegalArgumentException expected) {
            return;
        }

        throw new AssertionError(
            description + ": expected IllegalArgumentException"
        );
    }
}
