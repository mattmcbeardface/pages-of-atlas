package com.pagesofatlas;

import com.mojang.renderpearl.api.device.GpuDevice;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.textures.GpuTexture;
import com.mojang.renderpearl.api.textures.GpuTextureView;

/**
 * GPU-side PBR companions for one physical PagesOfAtlas page.
 *
 * The important invariant is:
 *
 *     diffuse(page, x, y)
 *     normal (page, x, y)
 *     specular(page, x, y)
 *
 * always describe the same logical sprite.
 *
 * There is no independent PBR stitch operation.
 */
public final class PagesOfAtlasPbrPage
    implements AutoCloseable {

    /*
     * Keep the logical POA atlas dimensions separate from the
     * physical PBR texture dimensions.
     *
     * PBR textures currently use the same physical resolution
     * as the corresponding diffuse POA page.
     *
     *     16384x16384 logical page
     *              ->
     *      16384x16384 PBR page
     */
    public static final int PBR_RESOLUTION_DIVISOR = 1;

    private final int page;

    private final int logicalWidth;
    private final int logicalHeight;

    private final int width;
    private final int height;
    private final int maxMipLevel;

    private GpuTexture normalTexture;
    private GpuTextureView normalView;

    private GpuTexture specularTexture;
    private GpuTextureView specularView;

    public PagesOfAtlasPbrPage(
        int page,
        int width,
        int height,
        int maxMipLevel
    ) {
        this.page = page;

        this.logicalWidth = width;
        this.logicalHeight = height;

        this.width =
            Math.max(
                1,
                width / PBR_RESOLUTION_DIVISOR
            );

        this.height =
            Math.max(
                1,
                height / PBR_RESOLUTION_DIVISOR
            );

        this.maxMipLevel = Math.max(0, maxMipLevel);
    }

    public void allocate() {
        close();

        GpuDevice device =
            RenderSystem.getDevice();

        /*
         * Match the physical diffuse atlas's complete mip chain.
         * Usage 15 matches Minecraft/Iris atlas textures:
         *
         * COPY_DST | COPY_SRC |
         * TEXTURE_BINDING | RENDER_ATTACHMENT
         */
        this.normalTexture =
            PagesOfAtlasTextureAllocation.createRgba8Texture2d(
                device,
                () ->
                    "PagesOfAtlas normal page "
                        + this.page,
                15,
                this.width,
                this.height,
                this.maxMipLevel
            );

        this.normalView =
            device.createTextureView(
                this.normalTexture
            );

        this.specularTexture =
            PagesOfAtlasTextureAllocation.createRgba8Texture2d(
                device,
                () ->
                    "PagesOfAtlas specular page "
                        + this.page,
                15,
                this.width,
                this.height,
                this.maxMipLevel
            );

        this.specularView =
            device.createTextureView(
                this.specularTexture
            );

        PagesOfAtlasClient.LOGGER.info(
            "[PBR PAGE] Allocated page {} PBR textures {}x{}, mip levels 0-{}, from logical {}x{} (1/{})",
            this.page,
            this.width,
            this.height,
            this.maxMipLevel,
            this.logicalWidth,
            this.logicalHeight,
            PBR_RESOLUTION_DIVISOR
        );
    }

    public int page() {
        return this.page;
    }

    public int logicalWidth() {
        return this.logicalWidth;
    }

    public int logicalHeight() {
        return this.logicalHeight;
    }

    public int width() {
        return this.width;
    }

    public int height() {
        return this.height;
    }

    public int maxMipLevel() {
        return this.maxMipLevel;
    }

    public GpuTexture normalTexture() {
        return this.normalTexture;
    }

    public GpuTextureView normalView() {
        return this.normalView;
    }

    public GpuTexture specularTexture() {
        return this.specularTexture;
    }

    public GpuTextureView specularView() {
        return this.specularView;
    }

    public boolean allocated() {
        return
            this.normalTexture != null
            && this.specularTexture != null;
    }

    @Override
    public void close() {
        if (this.normalView != null) {
            this.normalView.close();
            this.normalView = null;
        }

        if (this.normalTexture != null) {
            this.normalTexture.close();
            this.normalTexture = null;
        }

        if (this.specularView != null) {
            this.specularView.close();
            this.specularView = null;
        }

        if (this.specularTexture != null) {
            this.specularTexture.close();
            this.specularTexture = null;
        }
    }
}
