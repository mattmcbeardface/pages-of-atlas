package com.pagesofatlas;

/**
 * Registers PoA's external terrain samplers with Iris's sampler allocator.
 *
 * <p>The callback is deliberately dependency-free so the exact Iris
 * registration contract can be exercised without starting Minecraft or
 * creating an OpenGL context.</p>
 */
public final class PagesOfAtlasIrisSamplerRegistration {

    private PagesOfAtlasIrisSamplerRegistration() {}

    public static void register(
        int maxTextureUnits,
        ExternalSamplerRegistrar registrar
    ) {
        if (maxTextureUnits < 16) {
            throw new IllegalArgumentException(
                "PagesOfAtlas requires at least 16 fragment texture units; got "
                    + maxTextureUnits
            );
        }

        for (String name : PagesOfAtlasPbrPolicy.OVERFLOW_SAMPLERS) {
            int offset = PagesOfAtlasPbrPolicy.samplerOffset(name);
            registrar.addExternalSampler(
                maxTextureUnits - offset,
                name
            );
        }
    }

    @FunctionalInterface
    public interface ExternalSamplerRegistrar {
        void addExternalSampler(int textureUnit, String samplerName);
    }
}
