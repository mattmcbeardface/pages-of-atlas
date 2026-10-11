package com.pagesofatlas;

public final class PagesOfAtlasPagingPolicyTest {

    private PagesOfAtlasPagingPolicyTest() {}

    public static void main(String[] args) {
        expectPackingLimit(
            "smaller reported limits remain authoritative",
            8_192,
            8_192
        );

        expectPackingLimit(
            "16K-reported GPU uses the 16K ceiling",
            16_384,
            16_384
        );

        expectPackingLimit(
            "32K-reported GPU is capped before packing",
            16_384,
            32_768
        );

        expectPackingLimit(
            "larger reported limits cannot enlarge physical pages",
            16_384,
            65_536
        );

        expect(
            "16K-reported GPU pages a high-resolution atlas",
            true,
            4,
            16_384,
            16_384
        );

        expect(
            "post-pack extent check rejects any unexpected 32K page",
            true,
            1,
            32_768,
            32_768
        );

        expect(
            "32K-reported GPU still pages a one-axis overflow",
            true,
            1,
            32_768,
            16_384
        );

        expect(
            "ordinary block atlas remains vanilla",
            false,
            1,
            16_384,
            8_192
        );

        PagesOfAtlasPagingPolicy.validatePhysicalPageCount(
            4
        );

        expectFailure(
            "invalid renderer limit",
            () -> PagesOfAtlasPagingPolicy.blockPackingLimit(
                0
            )
        );

        expectFailure(
            "empty preflight",
            () -> PagesOfAtlasPagingPolicy.requiresBlockPaging(
                0,
                0,
                0
            )
        );

        expectStateFailure(
            "more than four physical pages",
            () -> PagesOfAtlasPagingPolicy.validatePhysicalPageCount(
                5
            )
        );

        System.out.println(
            "PagesOfAtlasPagingPolicyTest: all checks passed"
        );
    }

    private static void expect(
        String description,
        boolean expected,
        int pageCount,
        int width,
        int height
    ) {
        boolean actual =
            PagesOfAtlasPagingPolicy.requiresBlockPaging(
                pageCount,
                width,
                height
            );

        if (actual != expected) {
            throw new AssertionError(
                description
                    + ": expected "
                    + expected
                    + " but got "
                    + actual
            );
        }
    }

    private static void expectPackingLimit(
        String description,
        int expected,
        int reportedMax
    ) {
        int actual =
            PagesOfAtlasPagingPolicy.blockPackingLimit(
                reportedMax
            );

        if (actual != expected) {
            throw new AssertionError(
                description
                    + ": expected "
                    + expected
                    + " but got "
                    + actual
            );
        }
    }

    private static void expectFailure(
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

    private static void expectStateFailure(
        String description,
        Runnable operation
    ) {
        try {
            operation.run();
        } catch (IllegalStateException expected) {
            return;
        }

        throw new AssertionError(
            description + ": expected IllegalStateException"
        );
    }
}
