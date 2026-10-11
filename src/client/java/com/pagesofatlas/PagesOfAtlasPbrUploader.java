package com.pagesofatlas;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;

import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.renderpearl.api.commands.CommandEncoder;
import com.mojang.blaze3d.systems.RenderSystem;

import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.client.resources.metadata.animation.AnimationMetadataSection;
import net.minecraft.client.resources.metadata.animation.FrameSize;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.server.packs.resources.ResourceManager;

/**
 * Builds POA-owned PBR companions directly from the authoritative
 * PagesOfAtlas placement map.
 *
 * No independent PBR stitching occurs here.
 */
public final class PagesOfAtlasPbrUploader {

    /*
     * Iris LabPBR semantic defaults expressed through Minecraft
     * 26.3's NativeImage ARGB API:
     *
     * NORMAL   = RGBA(127,127,255,255) = ARGB 0xFF7F7FFF
     * SPECULAR = 0x00000000
     */
    private static final int DEFAULT_NORMAL =
        PagesOfAtlasPbrPolicy.NEUTRAL_NORMAL_ARGB;

    private static final int DEFAULT_SPECULAR =
        PagesOfAtlasPbrPolicy.DEFAULT_SPECULAR_ARGB;

    /*
     * Keep PBR uploads bounded so command submission overhead is
     * reduced without retaining an entire atlas worth of decoded
     * NativeImages in system RAM.
     */
    private static final int PBR_UPLOAD_BATCH_SIZE =
        16;

    private PagesOfAtlasPbrUploader() {}

    public static void uploadPage(
        PagesOfAtlasPbrPage page
    ) throws Exception {

        ResourceManager resources =
            Minecraft.getInstance()
                .getResourceManager();

        var placements =
            PagesOfAtlasRegistry.placementsForPage(
                TextureAtlas.LOCATION_BLOCKS,
                page.page()
            );

        if (placements.isEmpty()) {
            throw new IllegalStateException(
                "PBR page "
                    + page.page()
                    + " has no authoritative POA placements"
            );
        }

        page.allocate();

        /*
         * Initialize the atlas with Iris-neutral PBR values WITHOUT
         * allocating a full 16K NativeImage.
         *
         * A full 16384x16384 RGBA image is ~1 GiB. Two of them would
         * recreate exactly the transient RAM spike POA is trying to
         * eliminate.
         *
         * Instead, upload a reusable 256-row stripe.
         */
        PagesOfAtlasClient.LOGGER.info(
            "[PBR UPLOAD] Initializing neutral page {} with striped upload",
            page.page()
        );

        initializeTexture(
            page.normalTexture(),
            page,
            DEFAULT_NORMAL
        );
        initializeTexture(
            page.specularTexture(),
            page,
            DEFAULT_SPECULAR
        );

        int normalFound = 0;
        int normalUploaded = 0;

        int specularFound = 0;
        int specularUploaded = 0;

        int scaled = 0;
        int failed = 0;

        try (
            PbrUploadBatch uploadBatch =
                new PbrUploadBatch()
        ) {
            for (var placed : placements) {

            Identifier sprite =
                placed.sprite();

            var placement =
                placed.placement();

            UploadResult normal =
                uploadOne(
                    resources,
                    page,
                    sprite,
                    placement,
                    PagesOfAtlasPbrSourceResolver.Type.NORMAL,
                    uploadBatch
                );

            if (normal.found()) {
                normalFound++;
            }

            if (normal.uploaded()) {
                normalUploaded++;
            }

            if (normal.scaled()) {
                scaled++;
            }

            if (normal.failed()) {
                failed++;
            }

            UploadResult specular =
                uploadOne(
                    resources,
                    page,
                    sprite,
                    placement,
                    PagesOfAtlasPbrSourceResolver.Type.SPECULAR,
                    uploadBatch
                );

            if (specular.found()) {
                specularFound++;
            }

            if (specular.uploaded()) {
                specularUploaded++;
            }

            if (specular.scaled()) {
                scaled++;
            }

            if (specular.failed()) {
                failed++;
            }
            }
        }

        PagesOfAtlasClient.LOGGER.info(
            "[PBR UPLOAD] page={} sprites={} normal={}/{} specular={}/{} scaled={} failed={}",
            page.page(),
            placements.size(),
            normalUploaded,
            normalFound,
            specularUploaded,
            specularFound,
            scaled,
            failed
        );

        if (failed > 0) {
            throw new IllegalStateException(
                "PBR page "
                    + page.page()
                    + " had "
                    + failed
                    + " required companion upload failures"
            );
        }
    }

    private static void initializeTexture(
        com.mojang.renderpearl.api.textures.GpuTexture texture,
        PagesOfAtlasPbrPage page,
        int argb
    ) {
        final int stripeHeight = 256;

        for (int level = 0; level <= page.maxMipLevel(); level++) {
            int width =
                PagesOfAtlasPbrPolicy.mipDimension(page.width(), level);
            int height =
                PagesOfAtlasPbrPolicy.mipDimension(page.height(), level);
            int reusableHeight = Math.min(stripeHeight, height);

            try (
                NativeImage stripe =
                    new NativeImage(width, reusableHeight, false)
            ) {
                stripe.fillRect(0, 0, width, reusableHeight, argb);
                CommandEncoder encoder =
                    RenderSystem.getDevice().createCommandEncoder();
                List<NativeImage> shortStripes = new ArrayList<>();

                try {
                    for (int y = 0; y < height; y += stripeHeight) {
                        int remaining = Math.min(stripeHeight, height - y);
                        NativeImage upload = stripe;

                        if (remaining != reusableHeight) {
                            upload = new NativeImage(width, remaining, false);
                            upload.fillRect(0, 0, width, remaining, argb);
                            shortStripes.add(upload);
                        }

                        encoder.writeToTexture(
                            texture,
                            upload,
                            level,
                            0,
                            0,
                            y
                        );
                    }

                    encoder.submit();
                } finally {
                    for (NativeImage shortStripe : shortStripes) {
                        shortStripe.close();
                    }
                }
            }
        }
    }

    private static UploadResult uploadOne(
        ResourceManager resources,
        PagesOfAtlasPbrPage page,
        Identifier sprite,
        PagesOfAtlasRegistry.Placement placement,
        PagesOfAtlasPbrSourceResolver.Type type,
        PbrUploadBatch uploadBatch
    ) {
        var resourceOptional =
            PagesOfAtlasPbrSourceResolver.find(
                resources,
                sprite,
                type
            );

        if (resourceOptional.isEmpty()) {
            return UploadResult.NOT_FOUND;
        }

        Resource resource =
            resourceOptional.get();

        NativeImage decodedImage = null;
        NativeImage uploadImage = null;
        NativeImage[] mipImages = null;

        boolean scaled = false;

        try (
            InputStream stream =
                resource.open()
        ) {
            decodedImage =
                NativeImage.read(stream);

            /*
             * The diffuse atlas placement is authoritative.
             *
             * PBR images MUST occupy exactly the same logical
             * dimensions as the corresponding diffuse sprite.
             */
            var dimensionsOptional =
                PagesOfAtlasRegistry.spriteDimensions(
                    TextureAtlas.LOCATION_BLOCKS,
                    sprite
                );

            if (dimensionsOptional.isEmpty()) {
                PagesOfAtlasClient.LOGGER.error(
                    "[PBR UPLOAD] Missing POA dimensions for {}",
                    sprite
                );

                return UploadResult.FAILED;
            }

            var dimensions =
                dimensionsOptional.get();

            /* The diffuse placement and full resolution are authoritative. */
            int divisor =
                PagesOfAtlasPbrPage.PBR_RESOLUTION_DIVISOR;

            int targetWidth =
                Math.max(
                    1,
                    dimensions.width() / divisor
                );

            int targetHeight =
                Math.max(
                    1,
                    dimensions.height() / divisor
                );

            NativeImage sourceFrame =
                firstFrame(resource, decodedImage);

            if (
                sourceFrame.getWidth() == targetWidth
                && sourceFrame.getHeight() == targetHeight
            ) {
                uploadImage = sourceFrame;
            } else {
                /*
                 * PBR companions sometimes differ in resolution from
                 * the logical diffuse sprite. Scale them into POA's
                 * authoritative slot instead of allowing them to alter
                 * atlas layout.
                 *
                 * This also prevents a larger PBR image from writing
                 * into a neighboring POA slot.
                 */
                NativeImage scaledImage =
                    new NativeImage(
                        targetWidth,
                        targetHeight,
                        false
                    );

                sourceFrame.resizeSubRectTo(
                    0,
                    0,
                    sourceFrame.getWidth(),
                    sourceFrame.getHeight(),
                    scaledImage
                );

                uploadImage =
                    scaledImage;

                scaled = true;
            }

            if (sourceFrame != decodedImage && sourceFrame != uploadImage) {
                sourceFrame.close();
            }
            /*
             * Bounds safety.
             */
            int logicalDestX =
                placement.x()
                    + placement.padding();

            int logicalDestY =
                placement.y()
                    + placement.padding();

            /*
             * The current POA packing grid is aligned well beyond
             * the 2x reduction used by this experiment.
             *
             * Refuse silently-corrupt placement if a future pack
             * produces coordinates that cannot be represented
             * exactly at this reduction factor.
             */
            if (
                logicalDestX % divisor != 0
                || logicalDestY % divisor != 0
                || dimensions.width() % divisor != 0
                || dimensions.height() % divisor != 0
            ) {
                PagesOfAtlasClient.LOGGER.error(
                    "[PBR UPLOAD] Cannot exactly downscale {} placement for {} by divisor {}: dest={},{} size={}x{}",
                    type,
                    sprite,
                    divisor,
                    logicalDestX,
                    logicalDestY,
                    dimensions.width(),
                    dimensions.height()
                );

                return UploadResult.FAILED;
            }

            int destX =
                logicalDestX / divisor;

            int destY =
                logicalDestY / divisor;

            if (
                destX + uploadImage.getWidth()
                    > page.width()
                ||
                destY + uploadImage.getHeight()
                    > page.height()
            ) {
                PagesOfAtlasClient.LOGGER.error(
                    "[PBR UPLOAD] {} {} does not fit page {} at {},{} size={}x{} page={}x{}",
                    type,
                    sprite,
                    page.page(),
                    destX,
                    destY,
                    uploadImage.getWidth(),
                    uploadImage.getHeight(),
                    page.width(),
                    page.height()
                );

                return UploadResult.FAILED;
            }

            /*
             * Transfer ownership of the decoded image to the bounded
             * upload batch. The batch keeps NativeImage memory alive
             * until its command encoder has been submitted.
             */
            mipImages =
                PagesOfAtlasPbrMipmaps.generate(
                    uploadImage,
                    page.maxMipLevel(),
                    type
                );

            com.mojang.renderpearl.api.textures.GpuTexture texture =
                type == PagesOfAtlasPbrSourceResolver.Type.NORMAL
                    ? page.normalTexture()
                    : page.specularTexture();

            for (int level = 0; level < mipImages.length; level++) {
                NativeImage mipImage = mipImages[level];
                uploadBatch.queue(
                    texture,
                    mipImage,
                    level,
                    destX >> level,
                    destY >> level
                );

                mipImages[level] = null;
            }

            if (decodedImage == uploadImage) {
                decodedImage = null;
            }
            uploadImage = null;

            return new UploadResult(
                true,
                true,
                scaled,
                false
            );

        } catch (Exception t) {
            PagesOfAtlasClient.LOGGER.error(
                "[PBR UPLOAD] Failed {} {}",
                type,
                sprite,
                t
            );

            return UploadResult.FAILED;

        } finally {
            PagesOfAtlasPbrMipmaps.close(mipImages);

            if (
                uploadImage != null
                && uploadImage != decodedImage
                && !uploadImage.isClosed()
            ) {
                uploadImage.close();
            }

            if (decodedImage != null && !decodedImage.isClosed()) {
                decodedImage.close();
            }
        }
    }

    /**
     * Companion images may be animation sheets while the atlas slot stores a
     * single frame. Decode the first declared frame exactly as Iris does for
     * the initial atlas upload. Overflow animation advancement is outside
     * this uploader; the initial frame must still never be treated as a full
     * sprite and scaled into a distorted atlas slot.
     */
    private static NativeImage firstFrame(
        Resource resource,
        NativeImage image
    ) throws Exception {
        var animationOptional =
            resource.metadata().getSection(
                AnimationMetadataSection.TYPE
            );

        if (animationOptional.isEmpty()) {
            return image;
        }

        AnimationMetadataSection animation =
            animationOptional.get();
        FrameSize frameSize =
            animation.calculateFrameSize(
                image.getWidth(),
                image.getHeight()
            );

        if (
            frameSize.width() == image.getWidth()
            && frameSize.height() == image.getHeight()
        ) {
            return image;
        }

        if (
            frameSize.width() <= 0
            || frameSize.height() <= 0
            || image.getWidth() % frameSize.width() != 0
            || image.getHeight() % frameSize.height() != 0
        ) {
            throw new IllegalArgumentException(
                "Invalid PBR animation frame "
                    + frameSize.width()
                    + "x"
                    + frameSize.height()
                    + " for sheet "
                    + image.getWidth()
                    + "x"
                    + image.getHeight()
            );
        }

        int frameIndex =
            animation.frames()
                .filter(frames -> !frames.isEmpty())
                .map(frames -> frames.getFirst().index())
                .orElse(0);
        int framesPerRow = image.getWidth() / frameSize.width();
        int frameCount =
            framesPerRow
                * (image.getHeight() / frameSize.height());

        if (frameIndex < 0 || frameIndex >= frameCount) {
            throw new IllegalArgumentException(
                "PBR animation frame index "
                    + frameIndex
                    + " is outside 0.."
                    + (frameCount - 1)
            );
        }

        int sourceX =
            (frameIndex % framesPerRow) * frameSize.width();
        int sourceY =
            (frameIndex / framesPerRow) * frameSize.height();
        NativeImage frame =
            new NativeImage(
                frameSize.width(),
                frameSize.height(),
                false
            );

        for (int y = 0; y < frameSize.height(); y++) {
            for (int x = 0; x < frameSize.width(); x++) {
                frame.setPixel(
                    x,
                    y,
                    image.getPixel(sourceX + x, sourceY + y)
                );
            }
        }

        return frame;
    }

    /*
     * Bounded command batch for decoded PBR sprite images.
     *
     * NativeImage must remain alive until submit(), so ownership of
     * each queued image is retained here and released immediately
     * after the corresponding command batch is submitted.
     */
    private static final class PbrUploadBatch
        implements AutoCloseable {

        private final List<PendingPbrUpload>
            pending =
                new ArrayList<>();

        void queue(
            com.mojang.renderpearl.api.textures.GpuTexture texture,
            NativeImage image,
            int mipLevel,
            int destX,
            int destY
        ) {
            pending.add(
                new PendingPbrUpload(
                    texture,
                    image,
                    mipLevel,
                    destX,
                    destY
                )
            );

            if (
                pending.size()
                    >= PBR_UPLOAD_BATCH_SIZE
            ) {
                flush();
            }
        }

        private void flush() {
            if (pending.isEmpty()) {
                return;
            }

            try {
                CommandEncoder encoder =
                    RenderSystem.getDevice()
                        .createCommandEncoder();

                for (
                    PendingPbrUpload upload :
                    pending
                ) {
                    encoder.writeToTexture(
                        upload.texture(),
                        upload.image(),
                        upload.mipLevel(),
                        0,
                        upload.destX(),
                        upload.destY()
                    );
                }

                encoder.submit();

            } finally {
                for (
                    PendingPbrUpload upload :
                    pending
                ) {
                    upload.image().close();
                }

                pending.clear();
            }
        }

        @Override
        public void close() {
            flush();
        }
    }

    private record PendingPbrUpload(
        com.mojang.renderpearl.api.textures.GpuTexture texture,
        NativeImage image,
        int mipLevel,
        int destX,
        int destY
    ) {}

    private record UploadResult(
        boolean found,
        boolean uploaded,
        boolean scaled,
        boolean failed
    ) {
        private static final UploadResult NOT_FOUND =
            new UploadResult(
                false,
                false,
                false,
                false
            );

        private static final UploadResult FAILED =
            new UploadResult(
                true,
                false,
                false,
                true
            );
    }
}
