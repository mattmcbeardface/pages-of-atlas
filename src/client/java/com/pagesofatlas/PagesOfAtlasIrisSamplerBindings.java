package com.pagesofatlas;

import com.mojang.renderpearl.api.pipeline.BindGroupLayout;
import com.mojang.renderpearl.backend.api.BackendRenderPipeline;
import com.mojang.renderpearl.backend.opengl.GlProgram;
import com.mojang.renderpearl.backend.opengl.GlRenderPipeline;
import com.mojang.renderpearl.backend.opengl.GlTextureView;
import com.mojang.renderpearl.backend.opengl.Uniform;
import com.mojang.renderpearl.api.textures.GpuTextureView;

import com.pagesofatlas.compat.PagesOfAtlasTextureUnits;
import com.pagesofatlas.mixin.GlProgramAccessor;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

import org.lwjgl.opengl.GL33C;

/**
 * Restores RenderPearl sampler bindings discarded by Iris programs.
 *
 * <p>Iris replaces {@link GlProgram#setupBindGroupLayouts(List)} for its
 * terrain programs and rebuilds the program's uniform table whenever the
 * pipeline is bound. Iris only recognizes Minecraft's built-in sampler
 * names, so POA's physical-page entries otherwise remain {@code null} and
 * their GLSL uniforms retain texture unit zero.</p>
 *
 * <p>This integration runs against the program actually selected for every
 * draw. It installs RenderPearl {@link Uniform.Sampler} entries at the
 * existing bind-group indices and verifies the matching GLSL uniforms use
 * texture units reserved from Iris's allocator. RenderPearl then uploads the
 * texture views already supplied by the chunk renderer.</p>
 */
public final class PagesOfAtlasIrisSamplerBindings {

    private PagesOfAtlasIrisSamplerBindings() {}

    private static final String IRIS_PROGRAM =
        "net.irisshaders.iris.pipeline.programs.IrisProgram";

    private static final Set<Integer> REPORTED_PROGRAMS =
        ConcurrentHashMap.newKeySet();

    private static final AtomicBoolean REPORTED_REFLECTION_FAILURE =
        new AtomicBoolean();

    private static final AtomicBoolean REPORTED_LAYOUT_FAILURE =
        new AtomicBoolean();

    private static volatile Method createInfoMethod;

    private static final boolean VERIFY_GPU_BINDINGS =
        Boolean.getBoolean(
            "pagesofatlas.debugPbrBindings"
        );

    private static final int MAX_DIAGNOSTIC_RECORDS = 256;

    private static final Map<String, ExpectedTexture>
        EXPECTED_TEXTURES =
            new ConcurrentHashMap<>();

    private static final Set<String> REPORTED_BINDINGS =
        ConcurrentHashMap.newKeySet();

    public static void expectTexture(
        String samplerName,
        GpuTextureView view,
        int page,
        String kind
    ) {
        if (!VERIFY_GPU_BINDINGS) {
            return;
        }

        if (!(view instanceof GlTextureView glView)) {
            return;
        }

        EXPECTED_TEXTURES.put(
            samplerName,
            new ExpectedTexture(
                glView.glId(),
                view.getWidth(0),
                view.getHeight(0),
                page,
                kind
            )
        );
    }

    public static void clearDiagnostics() {
        EXPECTED_TEXTURES.clear();
        REPORTED_BINDINGS.clear();
    }

    /** Called after RenderPearl has uploaded the bind group. */
    public static void validateBoundTextures() {
        if (!VERIFY_GPU_BINDINGS || EXPECTED_TEXTURES.isEmpty()) {
            return;
        }

        int programId =
            GL33C.glGetInteger(GL33C.GL_CURRENT_PROGRAM);

        if (programId == 0) {
            return;
        }

        int oldActiveTexture =
            GL33C.glGetInteger(GL33C.GL_ACTIVE_TEXTURE);

        try {
            for (
                Map.Entry<String, ExpectedTexture> entry :
                EXPECTED_TEXTURES.entrySet()
            ) {
                String name = entry.getKey();
                ExpectedTexture expected = entry.getValue();
                int location =
                    GL33C.glGetUniformLocation(programId, name);

                if (location < 0) {
                    continue;
                }

                int unit =
                    GL33C.glGetUniformi(programId, location);
                GL33C.glActiveTexture(GL33C.GL_TEXTURE0 + unit);
                int boundTexture =
                    GL33C.glGetInteger(GL33C.GL_TEXTURE_BINDING_2D);
                int width =
                    GL33C.glGetTexLevelParameteri(
                        GL33C.GL_TEXTURE_2D,
                        0,
                        GL33C.GL_TEXTURE_WIDTH
                    );
                int height =
                    GL33C.glGetTexLevelParameteri(
                        GL33C.GL_TEXTURE_2D,
                        0,
                        GL33C.GL_TEXTURE_HEIGHT
                    );

                String reportKey =
                    programId
                        + ":"
                        + name
                        + ":"
                        + expected.textureId();

                if (
                    REPORTED_BINDINGS.size() >= MAX_DIAGNOSTIC_RECORDS
                    || !REPORTED_BINDINGS.add(reportKey)
                ) {
                    continue;
                }

                boolean correct =
                    unit == textureUnit(name)
                    && boundTexture == expected.textureId()
                    && width == expected.width()
                    && height == expected.height();

                if (correct) {
                    PagesOfAtlasClient.LOGGER.info(
                        "[PBR BINDING] program={} sampler={} location={} unit={} texture={} size={}x{} page={} kind={} status=OK",
                        programId,
                        name,
                        location,
                        unit,
                        boundTexture,
                        width,
                        height,
                        expected.page(),
                        expected.kind()
                    );
                } else {
                    PagesOfAtlasClient.LOGGER.error(
                        "[PBR BINDING] program={} sampler={} location={} unit={} expectedUnit={} texture={} expectedTexture={} size={}x{} expectedSize={}x{} page={} kind={} status=MISMATCH",
                        programId,
                        name,
                        location,
                        unit,
                        textureUnit(name),
                        boundTexture,
                        expected.textureId(),
                        width,
                        height,
                        expected.width(),
                        expected.height(),
                        expected.page(),
                        expected.kind()
                    );
                }
            }
        } finally {
            GL33C.glActiveTexture(oldActiveTexture);
        }
    }

    public static void configure(
        GlRenderPipeline pipeline,
        GlProgram program
    ) {
        if (!PagesOfAtlasVirtualAtlas.active()) {
            return;
        }

        if (!implementsInterface(
                program.getClass(),
                IRIS_PROGRAM
            )) {
            return;
        }

        int programId =
            program.getProgramId();

        if (
            GL33C.glGetInteger(
                GL33C.GL_CURRENT_PROGRAM
            ) != programId
        ) {
            return;
        }

        BackendRenderPipeline.CreateInfo createInfo =
            createInfo(pipeline);

        if (createInfo == null) {
            return;
        }

        List<BindGroupLayout.UniformDescription> descriptions =
            createInfo.uniforms();

        List<Uniform> uniforms =
            ((GlProgramAccessor)(Object)program)
                .pagesofatlas$getUniforms();

        BindingRepair repair =
            repairBindings(
                descriptions.stream()
                    .map(BindGroupLayout.UniformDescription::name)
                    .toList(),
                uniforms,
                programId,
                PagesOfAtlasTextureUnits.maxUnits(),
                new UniformAccess() {
                    @Override
                    public int location(
                        int activeProgram,
                        String name
                    ) {
                        return GL33C.glGetUniformLocation(
                            activeProgram,
                            name
                        );
                    }

                    @Override
                    public void assign(
                        int location,
                        int textureUnit
                    ) {
                        GL33C.glUniform1i(
                            location,
                            textureUnit
                        );
                    }
                }
            );

        if (repair.active() > 0) {
            if (REPORTED_PROGRAMS.add(programId)) {
                PagesOfAtlasClient.LOGGER.info(
                    "Configured {} active Iris samplers ({} unit repairs, {} RenderPearl bindings) for program {} ({}): {}",
                    repair.active(),
                    repair.assigned(),
                    repair.attached(),
                    program.getDebugLabel(),
                    programId,
                    repair.bindings()
                );
            }

            if (
                !repair.missingLayout().isEmpty()
                    && REPORTED_LAYOUT_FAILURE.compareAndSet(
                        false,
                        true
                    )
            ) {
                PagesOfAtlasClient.LOGGER.error(
                    "Iris program {} ({}) has active POA samplers without matching RenderPearl bind-group entries: {}; layout={}",
                    program.getDebugLabel(),
                    programId,
                    repair.missingLayout(),
                    descriptions.stream()
                        .map(BindGroupLayout.UniformDescription::name)
                        .toList()
                );
            }

            return;
        }

        if (
            hasActivePageSampler(programId)
                && REPORTED_LAYOUT_FAILURE.compareAndSet(
                    false,
                    true
                )
        ) {
            PagesOfAtlasClient.LOGGER.error(
                "Iris program {} ({}) has active POA page samplers, but its RenderPearl bind-group layout does not expose matching entries: {}",
                program.getDebugLabel(),
                programId,
                descriptions.stream()
                    .map(BindGroupLayout.UniformDescription::name)
                    .toList()
            );
        }
    }

    /**
     * Applies both halves of the runtime binding contract: the GLSL sampler
     * gets its reserved unit and RenderPearl's table gets a Sampler entry that
     * makes setupDraw attach the render-pass texture view to that same unit.
     */
    static BindingRepair repairBindings(
        List<String> descriptions,
        List<Uniform> uniforms,
        int programId,
        int maxTextureUnits,
        UniformAccess access
    ) {
        int active = 0;
        int assigned = 0;
        int attached = 0;
        List<String> bindings = new ArrayList<>();
        List<String> missingLayout = new ArrayList<>();

        for (String name : PagesOfAtlasPbrPolicy.OVERFLOW_SAMPLERS) {
            int textureUnit =
                maxTextureUnits
                    - PagesOfAtlasPbrPolicy.samplerOffset(name);
            int index = descriptions.indexOf(name);

            if (index >= 0 && index < uniforms.size()) {
                Uniform existing = uniforms.get(index);

                if (
                    existing instanceof Uniform.Sampler sampler
                        && sampler.samplerIndex() == textureUnit
                ) {
                    active++;
                    attached++;
                    bindings.add(name + "=" + textureUnit);
                    continue;
                }
            }

            int location = access.location(programId, name);

            if (location < 0) {
                continue;
            }

            active++;
            access.assign(location, textureUnit);
            assigned++;
            bindings.add(name + "=" + textureUnit);

            if (index < 0 || index >= uniforms.size()) {
                missingLayout.add(name);
                continue;
            }

            uniforms.set(index, new Uniform.Sampler(textureUnit));
            attached++;
        }

        return new BindingRepair(
            active,
            assigned,
            attached,
            List.copyOf(bindings),
            List.copyOf(missingLayout)
        );
    }

    private static BackendRenderPipeline.CreateInfo
        createInfo(GlRenderPipeline pipeline) {

        try {
            Method method =
                createInfoMethod;

            if (method == null) {
                method =
                    pipeline.getClass().getMethod(
                        "getCreateInfo"
                    );

                createInfoMethod =
                    method;
            }

            Object result =
                method.invoke(pipeline);

            if (
                result
                    instanceof BackendRenderPipeline.CreateInfo info
            ) {
                return info;
            }
        } catch (ReflectiveOperationException exception) {
            if (
                REPORTED_REFLECTION_FAILURE.compareAndSet(
                    false,
                    true
                )
            ) {
                PagesOfAtlasClient.LOGGER.error(
                    "Could not read Iris's RenderPearl pipeline layout; POA page samplers cannot be bound",
                    exception
                );
            }
        }

        return null;
    }

    private static int textureUnit(String name) {
        int offset =
            PagesOfAtlasPbrPolicy.samplerOffset(name);

        return offset < 0
            ? -1
            : PagesOfAtlasTextureUnits.maxUnits() - offset;
    }

    private static boolean hasActivePageSampler(
        int programId
    ) {
        for (String name : PagesOfAtlasPbrPolicy.OVERFLOW_SAMPLERS) {
            if (GL33C.glGetUniformLocation(programId, name) >= 0) {
                return true;
            }
        }

        return false;
    }

    private static boolean implementsInterface(
        Class<?> type,
        String interfaceName
    ) {
        for (
            Class<?> current = type;
            current != null;
            current = current.getSuperclass()
        ) {
            for (Class<?> implemented : current.getInterfaces()) {
                if (
                    implemented.getName()
                        .equals(interfaceName)
                    || implementsInterface(
                        implemented,
                        interfaceName
                    )
                ) {
                    return true;
                }
            }
        }

        return false;
    }

    private record ExpectedTexture(
        int textureId,
        int width,
        int height,
        int page,
        String kind
    ) {}

    interface UniformAccess {
        int location(int programId, String name);

        void assign(int location, int textureUnit);
    }

    record BindingRepair(
        int active,
        int assigned,
        int attached,
        List<String> bindings,
        List<String> missingLayout
    ) {}
}
