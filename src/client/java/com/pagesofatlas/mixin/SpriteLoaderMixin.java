package com.pagesofatlas.mixin;

import com.pagesofatlas.PagedTextureAtlasSprite;
import com.pagesofatlas.NonOwningPagedTextureAtlasSprite;
import com.pagesofatlas.LogicalVirtualAtlasSprite;
import com.pagesofatlas.PagesOfAtlasClient;
import com.pagesofatlas.PagesOfAtlasPager;
import com.pagesofatlas.PagesOfAtlasPagingPolicy;
import com.pagesofatlas.PagesOfAtlasRegistry;
import com.pagesofatlas.PagesOfAtlasVirtualAtlas;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;

import net.minecraft.client.Minecraft;
import net.minecraft.client.Options;
import net.minecraft.client.TextureFilteringMethod;
import net.minecraft.client.renderer.Sheets;
import net.minecraft.client.renderer.texture.MissingTextureAtlasSprite;
import net.minecraft.client.renderer.texture.SpriteContents;
import net.minecraft.client.renderer.texture.SpriteLoader;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.resources.Identifier;
import net.minecraft.util.Mth;

import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;

import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;

import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(SpriteLoader.class)
public abstract class SpriteLoaderMixin {

    @Unique
    private static final Identifier pagesofatlas$PAINTING_BACK =
        Identifier.withDefaultNamespace("back");

    @Unique
    private static final List<Identifier>
        pagesofatlas$VIRTUAL_PAGE_ANCHORS =
            List.of(
                Identifier.withDefaultNamespace("block/cobblestone"),
                Identifier.withDefaultNamespace(
                    "continuity_reserved/ctm/patrix/cobblestone/default/1"
                ),
                Identifier.withDefaultNamespace(
                    "continuity_reserved/ctm/patrix/cobblestone/default/2"
                ),
                Identifier.withDefaultNamespace(
                    "continuity_reserved/ctm/patrix/cobblestone/default/3"
                )
            );

    @Unique
    private static final boolean pagesofatlas$LOG_PAGING_DECISIONS =
        Boolean.getBoolean("pagesofatlas.debugPaging");

    @Shadow
    @Final
    private Identifier location;

    @Shadow
    @Final
    @Mutable
    private int maxSupportedTextureSize;

    @Unique
    private int pagesofatlas$rendererReportedMaxTextureSize = -1;

    @Inject(
        method = "stitch",
        at = @At("HEAD"),
        cancellable = true
    )
    private void pagesofatlas$stitch(
        List<SpriteContents> sprites,
        int maxMipmapLevels,
        Executor executor,
        CallbackInfoReturnable<SpriteLoader.Preparations> cir
    ) {
        PagesOfAtlasRegistry.beginAtlas(
            location
        );

        /*
         * Capture the logical sprite dimensions at stitch time.
         *
         * This is the authoritative source for future PBR companion
         * construction. We deliberately record dimensions here rather
         * than querying AtlasManager later during resource reload.
         */
        for (SpriteContents sprite : sprites) {
            PagesOfAtlasRegistry.recordSpriteDimensions(
                location,
                sprite.name(),
                sprite.width(),
                sprite.height()
            );
        }


        int minTexelSize =
            Integer.MAX_VALUE;

        int lowestOneBit =
            1 << maxMipmapLevels;

        for (SpriteContents sprite :
            sprites) {

            minTexelSize =
                Math.min(
                    minTexelSize,
                    Math.min(
                        sprite.width(),
                        sprite.height()
                    )
                );

            int lowestTextureBit =
                Math.min(
                    Integer.lowestOneBit(
                        sprite.width()
                    ),
                    Integer.lowestOneBit(
                        sprite.height()
                    )
                );

            if (lowestTextureBit <
                lowestOneBit) {

                lowestOneBit =
                    lowestTextureBit;
            }
        }

        int minSize =
            Math.min(
                minTexelSize,
                lowestOneBit
            );

        int minPowerOfTwo =
            Mth.log2(minSize);

        int mipLevel;

        if (minPowerOfTwo <
            maxMipmapLevels) {

            mipLevel =
                minPowerOfTwo;

        } else {
            mipLevel =
                maxMipmapLevels;
        }

        Options options =
            Minecraft.getInstance().options;

        int anisotropyBit =
            options.textureFiltering().get()
                != TextureFilteringMethod.ANISOTROPIC
                ? 0
                : options.maxAnisotropyBit()
                    .get();

        int padding =
            (1 << mipLevel)
                << Mth.clamp(
                    anisotropyBit - 1,
                    0,
                    4
                );

        boolean paintingAtlas =
            location.equals(Sheets.PAINTINGS_SHEET);

        SpriteContents paintingBack =
            paintingAtlas
                ? sprites.stream()
                    .filter(sprite ->
                        sprite.name().equals(
                            pagesofatlas$PAINTING_BACK
                        )
                    )
                    .findFirst()
                    .orElse(null)
                : null;

        PagesOfAtlasPager.Result<SpriteContents>
            result;

        boolean virtualAtlas = false;

        boolean blockAtlas =
            location.equals(
                net.minecraft.client.renderer.texture.TextureAtlas
                    .LOCATION_BLOCKS
            );

        try {
            if (
                blockAtlas
                && pagesofatlas$rendererReportedMaxTextureSize < 0
            ) {
                pagesofatlas$rendererReportedMaxTextureSize =
                    maxSupportedTextureSize;
            }

            int rendererReportedMax =
                blockAtlas
                    ? pagesofatlas$rendererReportedMaxTextureSize
                    : maxSupportedTextureSize;

            int packingLimit =
                blockAtlas
                    ? PagesOfAtlasPagingPolicy.blockPackingLimit(
                        rendererReportedMax
                    )
                    : maxSupportedTextureSize;

            if (blockAtlas) {
                /*
                 * SpriteLoader's vanilla stitch reads this same field after
                 * the HEAD injection returns. Capping it here guarantees the
                 * one-page vanilla path cannot expand beyond a PoA physical
                 * page either.
                 */
                maxSupportedTextureSize = packingLimit;
            }

            if (paintingBack != null) {
                result =
                    PagesOfAtlasPager.packWithReplicatedEntry(
                        sprites,
                        packingLimit,
                        packingLimit,
                        mipLevel,
                        padding,
                        paintingBack
                    );
            } else {
                result =
                    PagesOfAtlasPager.pack(
                        sprites,
                        packingLimit,
                        packingLimit,
                        mipLevel,
                        padding
                    );
            }

            int maxPreflightWidth =
                result.pages().stream()
                    .mapToInt(
                        PagesOfAtlasPager.Page::width
                    )
                    .max()
                    .orElse(0);

            int maxPreflightHeight =
                result.pages().stream()
                    .mapToInt(
                        PagesOfAtlasPager.Page::height
                    )
                    .max()
                    .orElse(0);

            boolean pagingRequired =
                blockAtlas
                    && PagesOfAtlasPagingPolicy.requiresBlockPaging(
                        result.pages().size(),
                        maxPreflightWidth,
                        maxPreflightHeight
                    );

            if (
                blockAtlas
                && pagesofatlas$LOG_PAGING_DECISIONS
            ) {
                PagesOfAtlasClient.LOGGER.info(
                    "[VIRTUAL ATLAS DEBUG] block preflight: reportedMax={}, packingLimit={}, requestedMip={}, effectiveMip={}, padding={}, pages={}, maxPageWidth={}, maxPageHeight={}, pagingRequired={}",
                    rendererReportedMax,
                    packingLimit,
                    maxMipmapLevels,
                    mipLevel,
                    padding,
                    result.pages().size(),
                    maxPreflightWidth,
                    maxPreflightHeight,
                    pagingRequired
                );
            }

            virtualAtlas =
                PagesOfAtlasVirtualAtlas.selectForCurrentStitch(
                    location,
                    pagingRequired
                );

            if (virtualAtlas) {
                if (
                    rendererReportedMax
                        < PagesOfAtlasVirtualAtlas.CELL_SIZE
                ) {
                    throw new IllegalStateException(
                        "The virtual atlas requires 16384x16384 texture support; reported maximum is "
                            + rendererReportedMax
                    );
                }

                result =
                    PagesOfAtlasPager.packVirtualAtlas(
                        sprites,
                        mipLevel,
                        padding,
                        pagesofatlas$VIRTUAL_PAGE_ANCHORS
                    );
            }
        } catch (Throwable t) {
            PagesOfAtlasClient.LOGGER.error(
                "PagesOfAtlas preflight failed for {}",
                location,
                t
            );

            if (blockAtlas) {
                PagesOfAtlasRegistry.endAtlas();

                if (t instanceof Error error) {
                    throw error;
                }

                throw new IllegalStateException(
                    "PagesOfAtlas cannot safely prepare the block atlas; refusing a monolithic fallback",
                    t
                );
            }

            return;
        }

        /*
         * A one-page atlas does not need us.
         * Let vanilla perform its normal stitch.
         */
        if (result.pages().size() <= 1) {
            return;
        }

        /*
         * The current PagesOfAtlas shader layout supports
         * four physical block-atlas pages.
         *
         * Fail explicitly rather than silently rendering
         * pages beyond the available GPU sampler bindings.
         */
        if (
            result.pages().size()
                > com.pagesofatlas.PagesOfAtlasRenderPipelines.MAX_BLOCK_PAGES
        ) {
            PagesOfAtlasRegistry.endAtlas();

            throw new IllegalStateException(
                "PagesOfAtlas currently supports at most "
                    + com.pagesofatlas.PagesOfAtlasRenderPipelines.MAX_BLOCK_PAGES
                    + " atlas pages; "
                    + location
                    + " requires "
                    + result.pages().size()
            );
        }

        /*
         * This atlas really needs paging.
         */
        PagesOfAtlasRegistry.publishCurrent(
            result
        );

        Map<Identifier, TextureAtlasSprite>
            combinedRegions =
                new HashMap<>();

        List<PagesOfAtlasRegistry.PageUpload>
            pageUploads =
                new java.util.ArrayList<>();

        TextureAtlasSprite logicalMissing =
            null;

        for (PagesOfAtlasPager.Page<SpriteContents>
            page : result.pages()) {

            Map<Identifier, TextureAtlasSprite>
                pageRegions =
                    new HashMap<>();

            TextureAtlasSprite pageMissing =
                null;

            TextureAtlasSprite firstSprite =
                null;

            TextureAtlasSprite firstAnySprite =
                null;

            Identifier physicalAtlas =
                PagesOfAtlasRegistry.physicalAtlasLocation(
                    location,
                    page.number()
                );

            for (
                PagesOfAtlasPager.Placement<SpriteContents>
                    placement :
                page.placements()
            ) {
                SpriteContents contents =
                    placement.entry();

                boolean replicatedPaintingBack =
                    paintingBack != null &&
                    contents == paintingBack;

                Identifier spriteAtlas =
                    paintingAtlas
                        ? physicalAtlas
                        : location;

                PagedTextureAtlasSprite sprite;

                if (replicatedPaintingBack &&
                    page.number() > 0) {

                    sprite =
                        new NonOwningPagedTextureAtlasSprite(
                            spriteAtlas,
                            contents,
                            page.width(),
                            page.height(),
                            placement.x(),
                            placement.y(),
                            placement.padding(),
                            page.number()
                        );
                } else {
                    sprite =
                        new PagedTextureAtlasSprite(
                            spriteAtlas,
                            contents,
                            page.width(),
                            page.height(),
                            placement.x(),
                            placement.y(),
                            placement.padding(),
                            page.number()
                        );
                }

                TextureAtlasSprite logicalSprite =
                    sprite;

                if (virtualAtlas) {
                    logicalSprite =
                        new LogicalVirtualAtlasSprite(
                            location,
                            contents,
                            PagesOfAtlasVirtualAtlas.virtualX(
                                page.number(),
                                placement.x()
                            ),
                            PagesOfAtlasVirtualAtlas.virtualY(
                                page.number(),
                                placement.y()
                            ),
                            placement.padding()
                        );
                }

                if (firstAnySprite == null) {
                    firstAnySprite =
                        sprite;
                }

                if (firstSprite == null &&
                    !replicatedPaintingBack) {

                    firstSprite =
                        sprite;
                }

                if (replicatedPaintingBack) {
                    /*
                     * The logical painting atlas exposes page zero's
                     * owning back sprite. Page-specific copies remain
                     * reachable through their physical atlases.
                     */
                    combinedRegions.putIfAbsent(
                        contents.name(),
                        logicalSprite
                    );
                } else {
                    combinedRegions.put(
                        contents.name(),
                        logicalSprite
                    );
                }

                pageRegions.put(
                    contents.name(),
                    sprite
                );

                if (
                    contents.name().equals(
                        MissingTextureAtlasSprite
                            .getLocation()
                    )
                ) {
                    pageMissing =
                        sprite;

                    logicalMissing =
                        logicalSprite;
                }
            }

            if (firstSprite == null) {
                firstSprite =
                    firstAnySprite;
            }

            /*
             * TextureAtlas.upload() requires every physical
             * atlas to have a "missing" entry.
             *
             * For secondary physical pages we only use the
             * atlas as a GPU texture, not for sprite lookup.
             * If missingno was packed on another page, alias
             * one existing sprite under the missingno key.
             *
             * We remove its original page-map key first so
             * TextureAtlas only uploads that object once.
             */
            if (pageMissing == null &&
                firstSprite != null) {

                pageRegions.remove(
                    firstSprite.contents()
                        .name()
                );

                pageRegions.put(
                    MissingTextureAtlasSprite
                        .getLocation(),
                    firstSprite
                );

                pageMissing =
                    firstSprite;
            }

            CompletableFuture<Void>
                pageReady =
                    CompletableFuture.completedFuture(
                        null
                    );

            SpriteLoader.Preparations
                pagePreparation =
                    new SpriteLoader.Preparations(
                        page.width(),
                        page.height(),
                        mipLevel,
                        pageMissing,
                        Map.copyOf(
                            pageRegions
                        ),
                        pageReady
                    );

            pageUploads.add(
                new PagesOfAtlasRegistry.PageUpload(
                    page.number(),
                    PagesOfAtlasRegistry
                        .physicalAtlasLocation(
                            location,
                            page.number()
                        ),
                    pagePreparation
                )
            );
        }

        if (logicalMissing == null) {
            logicalMissing =
                combinedRegions.get(
                    MissingTextureAtlasSprite
                        .getLocation()
                );
        }

        if (logicalMissing == null &&
            !combinedRegions.isEmpty()) {

            logicalMissing =
                combinedRegions.values()
                    .iterator()
                    .next();
        }

        /*
         * Generate mipmaps exactly once for the original
         * SpriteContents objects.
         */
        CompletableFuture<Void>
            readyForUpload =
                CompletableFuture.runAsync(
                    () -> sprites.forEach(
                        sprite ->
                            sprite.increaseMipLevel(
                                mipLevel
                            )
                    ),
                    executor
                );

        /*
         * Vanilla AtlasManager receives this combined map so all
         * logical sprites remain available regardless of page.
         */
        SpriteLoader.Preparations combined =
            new SpriteLoader.Preparations(
                virtualAtlas
                    ? PagesOfAtlasVirtualAtlas.VIRTUAL_SIZE
                    : result.pages()
                        .getFirst()
                        .width(),
                virtualAtlas
                    ? PagesOfAtlasVirtualAtlas.VIRTUAL_SIZE
                    : result.pages()
                        .getFirst()
                        .height(),
                mipLevel,
                logicalMissing,
                Map.copyOf(
                    combinedRegions
                ),
                readyForUpload
            );

        /*
         * Make every physical page wait for that same mip
         * generation task.
         */
        List<PagesOfAtlasRegistry.PageUpload>
            finalPageUploads =
                pageUploads.stream()
                    .map(
                        upload ->
                            new PagesOfAtlasRegistry.PageUpload(
                                upload.page(),
                                upload.physicalAtlas(),
                                new SpriteLoader.Preparations(
                                    upload.preparations()
                                        .width(),
                                    upload.preparations()
                                        .height(),
                                    mipLevel,
                                    upload.preparations()
                                        .missing(),
                                    upload.preparations()
                                        .regions(),
                                    readyForUpload
                                )
                            )
                    )
                    .toList();

        PagesOfAtlasRegistry.publishUploadBundle(
            location,
            new PagesOfAtlasRegistry.UploadBundle(
                combined,
                finalPageUploads,
                PagesOfAtlasRegistry.currentGeneration()
            )
        );

        if (virtualAtlas) {
            PagesOfAtlasClient.LOGGER.info(
                "[VIRTUAL ATLAS] Exposed {} as one logical {}x{} atlas; the combined preparation is intercepted and never allocated on the GPU",
                location,
                PagesOfAtlasVirtualAtlas.VIRTUAL_SIZE,
                PagesOfAtlasVirtualAtlas.VIRTUAL_SIZE
            );

            for (
                int page = 0;
                page < pagesofatlas$VIRTUAL_PAGE_ANCHORS.size();
                page++
            ) {
                PagesOfAtlasClient.LOGGER.debug(
                    "[VIRTUAL ATLAS] Page {} anchor: {} (cell {},{})",
                    page,
                    result.pages()
                        .get(page)
                        .placements()
                        .getFirst()
                        .name(),
                    PagesOfAtlasVirtualAtlas.cellX(page),
                    PagesOfAtlasVirtualAtlas.cellY(page)
                );
            }
        }

        cir.setReturnValue(
            combined
        );

        PagesOfAtlasRegistry.endAtlas();
    }

    @Inject(
        method = "stitch",
        at = @At("RETURN")
    )
    private void pagesofatlas$finishNormalStitch(
        List<SpriteContents> sprites,
        int maxMipmapLevels,
        Executor executor,
        CallbackInfoReturnable<SpriteLoader.Preparations> cir
    ) {
        if (
            PagesOfAtlasRegistry
                .uploadBundle(location)
                .isEmpty()
        ) {
            PagesOfAtlasRegistry.stageVanillaUpload(
                location,
                cir.getReturnValue()
            );
        }

        PagesOfAtlasRegistry.endAtlas();
    }
}
