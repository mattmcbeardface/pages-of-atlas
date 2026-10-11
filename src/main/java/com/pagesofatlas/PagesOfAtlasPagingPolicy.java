package com.pagesofatlas;

/**
 * Hardware-independent policy for deciding when the block atlas must use
 * Pages of Atlas's fixed physical pages.
 *
 * <p>A renderer may report support for textures larger than a PoA physical
 * page. That reported value must not be passed through as the block stitcher
 * ceiling or used to disable paging.</p>
 */
public final class PagesOfAtlasPagingPolicy {

    private PagesOfAtlasPagingPolicy() {}

    public static final int MAX_PHYSICAL_BLOCK_ATLAS_SIZE = 16_384;
    public static final int MAX_PHYSICAL_BLOCK_ATLAS_PAGES = 4;

    /**
     * Returns the hard ceiling that must be passed to the block-atlas packer.
     * A larger renderer-reported limit never enlarges a PoA physical page.
     */
    public static int blockPackingLimit(
        int rendererReportedMaxTextureSize
    ) {
        if (rendererReportedMaxTextureSize <= 0) {
            throw new IllegalArgumentException(
                "Renderer-reported maximum texture size must be positive"
            );
        }

        return Math.min(
            rendererReportedMaxTextureSize,
            MAX_PHYSICAL_BLOCK_ATLAS_SIZE
        );
    }

    public static boolean requiresBlockPaging(
        int preflightPageCount,
        int preflightWidth,
        int preflightHeight
    ) {
        if (preflightPageCount <= 0) {
            throw new IllegalArgumentException(
                "Block-atlas preflight must produce at least one page"
            );
        }

        if (preflightWidth <= 0 || preflightHeight <= 0) {
            throw new IllegalArgumentException(
                "Block-atlas preflight dimensions must be positive"
            );
        }

        return preflightPageCount > 1
            || preflightWidth > MAX_PHYSICAL_BLOCK_ATLAS_SIZE
            || preflightHeight > MAX_PHYSICAL_BLOCK_ATLAS_SIZE;
    }

    public static void validatePhysicalPageCount(
        int physicalPageCount
    ) {
        if (physicalPageCount <= 0) {
            throw new IllegalArgumentException(
                "The virtual block atlas must contain at least one page"
            );
        }

        if (
            physicalPageCount
                > MAX_PHYSICAL_BLOCK_ATLAS_PAGES
        ) {
            throw new IllegalStateException(
                "The virtual block atlas supports at most "
                    + MAX_PHYSICAL_BLOCK_ATLAS_PAGES
                    + " physical pages, but packing requires "
                    + physicalPageCount
            );
        }
    }
}
