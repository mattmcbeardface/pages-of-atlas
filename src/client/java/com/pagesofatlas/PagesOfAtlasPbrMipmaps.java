package com.pagesofatlas;

import com.mojang.blaze3d.platform.NativeImage;

/** Generates the same channel-aware mip chain Iris uses for LabPBR. */
public final class PagesOfAtlasPbrMipmaps {

    private PagesOfAtlasPbrMipmaps() {}

    public static NativeImage[] generate(
        NativeImage base,
        int maxMipLevel,
        PagesOfAtlasPbrSourceResolver.Type type
    ) {
        NativeImage[] result =
            new NativeImage[maxMipLevel + 1];

        result[0] = base;

        try {
            for (int level = 1; level <= maxMipLevel; level++) {
                NativeImage previous = result[level - 1];
                int width = Math.max(1, previous.getWidth() >> 1);
                int height = Math.max(1, previous.getHeight() >> 1);
                NativeImage next = new NativeImage(width, height, false);

                for (int y = 0; y < height; y++) {
                    int y0 = Math.min(previous.getHeight() - 1, y * 2);
                    int y1 = Math.min(previous.getHeight() - 1, y0 + 1);

                    for (int x = 0; x < width; x++) {
                        int x0 = Math.min(previous.getWidth() - 1, x * 2);
                        int x1 = Math.min(previous.getWidth() - 1, x0 + 1);

                        int a = previous.getPixel(x0, y0);
                        int b = previous.getPixel(x1, y0);
                        int c = previous.getPixel(x0, y1);
                        int d = previous.getPixel(x1, y1);

                        int blended =
                            type == PagesOfAtlasPbrSourceResolver.Type.SPECULAR
                                ? PagesOfAtlasPbrPolicy.blendSpecularArgb(a, b, c, d)
                                : PagesOfAtlasPbrPolicy.blendNormalArgb(a, b, c, d);

                        next.setPixel(x, y, blended);
                    }
                }

                result[level] = next;
            }

            return result;
        } catch (Throwable failure) {
            close(result);
            throw failure;
        }
    }

    public static void close(NativeImage[] images) {
        if (images == null) {
            return;
        }

        for (NativeImage image : images) {
            if (image != null && !image.isClosed()) {
                image.close();
            }
        }
    }
}
