package com.pagesofatlas;

import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.commands.CommandEncoder;
import com.mojang.renderpearl.api.device.GpuDevice;
import com.mojang.renderpearl.api.textures.GpuTexture;
import com.mojang.renderpearl.api.textures.GpuTextureView;

/** Dedicated neutral PBR bindings used while lazy pages are unavailable. */
public final class PagesOfAtlasPbrFallbackTextures {

    private static GpuTexture normalTexture;
    private static GpuTextureView normalView;
    private static GpuTexture specularTexture;
    private static GpuTextureView specularView;
    private static int allocatedMaxMip = -1;

    private PagesOfAtlasPbrFallbackTextures() {}

    public static synchronized void ensure(int maxMipLevel) {
        RenderSystem.assertOnRenderThread();

        int requested = Math.max(0, maxMipLevel);
        if (
            allocatedMaxMip == requested
            && normalView != null
            && specularView != null
        ) {
            return;
        }

        clear();

        int size = 1 << requested;
        GpuDevice device = RenderSystem.getDevice();

        normalTexture = createTexture(
            device,
            "PagesOfAtlas neutral normal fallback",
            size,
            requested
        );
        normalView = device.createTextureView(normalTexture);

        specularTexture = createTexture(
            device,
            "PagesOfAtlas default specular fallback",
            size,
            requested
        );
        specularView = device.createTextureView(specularTexture);

        try {
            initializeAllMips(
                normalTexture,
                size,
                requested,
                PagesOfAtlasPbrPolicy.NEUTRAL_NORMAL_ARGB
            );
            initializeAllMips(
                specularTexture,
                size,
                requested,
                PagesOfAtlasPbrPolicy.DEFAULT_SPECULAR_ARGB
            );
            allocatedMaxMip = requested;
        } catch (Throwable failure) {
            clear();
            throw failure;
        }

        PagesOfAtlasClient.LOGGER.info(
            "[PBR FALLBACK] Allocated dedicated neutral normal/specular textures with mip levels 0-{}",
            requested
        );
    }

    private static GpuTexture createTexture(
        GpuDevice device,
        String label,
        int size,
        int maxMipLevel
    ) {
        return PagesOfAtlasTextureAllocation.createRgba8Texture2d(
            device,
            () -> label,
            15,
            size,
            size,
            maxMipLevel
        );
    }

    private static void initializeAllMips(
        GpuTexture texture,
        int size,
        int maxMipLevel,
        int argb
    ) {
        CommandEncoder encoder =
            RenderSystem.getDevice().createCommandEncoder();

        NativeImage[] images = new NativeImage[maxMipLevel + 1];
        try {
            for (int level = 0; level <= maxMipLevel; level++) {
                int dimension =
                    PagesOfAtlasPbrPolicy.mipDimension(size, level);
                NativeImage image =
                    new NativeImage(dimension, dimension, false);
                image.fillRect(0, 0, dimension, dimension, argb);
                images[level] = image;

                encoder.writeToTexture(
                    texture,
                    image,
                    level,
                    0,
                    0,
                    0
                );
            }
            encoder.submit();
        } finally {
            PagesOfAtlasPbrMipmaps.close(images);
        }
    }

    public static synchronized GpuTextureView normalView() {
        if (normalView == null) {
            throw new IllegalStateException(
                "POA neutral normal fallback was not initialized at the pre-frame boundary"
            );
        }
        return normalView;
    }

    public static synchronized GpuTextureView specularView() {
        if (specularView == null) {
            throw new IllegalStateException(
                "POA default specular fallback was not initialized at the pre-frame boundary"
            );
        }
        return specularView;
    }

    public static synchronized boolean allocated() {
        return normalView != null && specularView != null;
    }

    public static synchronized void clear() {
        RenderSystem.assertOnRenderThread();

        if (normalView != null) {
            normalView.close();
            normalView = null;
        }
        if (normalTexture != null) {
            normalTexture.close();
            normalTexture = null;
        }
        if (specularView != null) {
            specularView.close();
            specularView = null;
        }
        if (specularTexture != null) {
            specularTexture.close();
            specularTexture = null;
        }
        allocatedMaxMip = -1;
    }
}
