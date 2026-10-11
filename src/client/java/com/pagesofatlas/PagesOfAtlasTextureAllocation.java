package com.pagesofatlas;

import com.mojang.renderpearl.api.GpuFormat;
import com.mojang.renderpearl.api.device.GpuDevice;
import com.mojang.renderpearl.api.textures.GpuTexture;

import java.util.function.Supplier;

/** Centralizes Minecraft 26.3's 2D texture-creation argument contract. */
public final class PagesOfAtlasTextureAllocation {

    private PagesOfAtlasTextureAllocation() {}

    public static GpuTexture createRgba8Texture2d(
        GpuDevice device,
        Supplier<String> label,
        int usage,
        int width,
        int height,
        int maxMipLevel
    ) {
        if (width <= 0 || height <= 0) {
            throw new IllegalArgumentException(
                "2D texture dimensions must be positive"
            );
        }

        if (maxMipLevel < 0) {
            throw new IllegalArgumentException(
                "Maximum mip level must not be negative"
            );
        }

        int mipLevels = maxMipLevel + 1;
        int availableMipLevels =
            32 - Integer.numberOfLeadingZeros(
                Math.max(width, height)
            );

        if (mipLevels > availableMipLevels) {
            throw new IllegalArgumentException(
                "Texture "
                    + width
                    + "x"
                    + height
                    + " supports at most "
                    + availableMipLevels
                    + " mip levels, requested "
                    + mipLevels
            );
        }

        /*
         * Minecraft 26.3 GpuDevice contract:
         *
         * createTexture(label, usage, format,
         *               width, height, depthOrLayers, mipLevels)
         *
         * A supported ordinary 2D texture always has one depth/layer.
         */
        return device.createTexture(
            label,
            usage,
            GpuFormat.RGBA8_UNORM,
            width,
            height,
            1,
            mipLevels
        );
    }
}
