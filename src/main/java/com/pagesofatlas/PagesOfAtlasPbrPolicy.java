package com.pagesofatlas;

/**
 * Dependency-free LabPBR defaults and mip blending rules.
 *
 * <p>Colors use Minecraft 26.3's public NativeImage ARGB contract.</p>
 */
public final class PagesOfAtlasPbrPolicy {

    public static final int NEUTRAL_NORMAL_ARGB =
        0xFF7F7FFF;

    public static final int DEFAULT_SPECULAR_ARGB =
        0x00000000;

    public static final String[] OVERFLOW_SAMPLERS = {
        "u_BlockNormalTex1",
        "u_BlockSpecularTex1",
        "u_BlockNormalTex2",
        "u_BlockSpecularTex2",
        "u_BlockNormalTex3",
        "u_BlockSpecularTex3",
        "u_BlockTex1",
        "u_BlockTex2",
        "u_BlockTex3"
    };

    private PagesOfAtlasPbrPolicy() {}

    public static int mipDimension(
        int baseDimension,
        int level
    ) {
        if (baseDimension <= 0 || level < 0) {
            throw new IllegalArgumentException(
                "Invalid mip dimension "
                    + baseDimension
                    + " at level "
                    + level
            );
        }

        return Math.max(1, baseDimension >> level);
    }

    public static int blendNormalArgb(
        int a,
        int b,
        int c,
        int d
    ) {
        return packArgb(
            linear(alpha(a), alpha(b), alpha(c), alpha(d)),
            linear(red(a), red(b), red(c), red(d)),
            linear(green(a), green(b), green(c), green(d)),
            linear(blue(a), blue(b), blue(c), blue(d))
        );
    }

    /** Matches Iris's LabPBR SPECULAR_MIPMAP_GENERATOR. */
    public static int blendSpecularArgb(
        int a,
        int b,
        int c,
        int d
    ) {
        return packArgb(
            discrete(
                alpha(a), alpha(b), alpha(c), alpha(d),
                value -> value < 255 ? 0 : 1
            ),
            linear(red(a), red(b), red(c), red(d)),
            discrete(
                green(a), green(b), green(c), green(d),
                value -> value < 230 ? 0 : value - 229
            ),
            discrete(
                blue(a), blue(b), blue(c), blue(d),
                value -> value < 65 ? 0 : 1
            )
        );
    }

    public static int samplerOffset(String name) {
        for (int index = 0; index < OVERFLOW_SAMPLERS.length; index++) {
            if (OVERFLOW_SAMPLERS[index].equals(name)) {
                return 9 - index;
            }
        }

        return -1;
    }

    private static int discrete(
        int a,
        int b,
        int c,
        int d,
        TypeFunction typeFunction
    ) {
        int typeA = typeFunction.apply(a);
        int typeB = typeFunction.apply(b);
        int typeC = typeFunction.apply(c);
        int typeD = typeFunction.apply(d);

        int target =
            selectTargetType(
                typeA,
                typeB,
                typeC,
                typeD
            );

        int sum = 0;
        int count = 0;

        if (typeA == target) {
            sum += a;
            count++;
        }
        if (typeB == target) {
            sum += b;
            count++;
        }
        if (typeC == target) {
            sum += c;
            count++;
        }
        if (typeD == target) {
            sum += d;
            count++;
        }

        return sum / count;
    }

    static int selectTargetType(
        int a,
        int b,
        int c,
        int d
    ) {
        if (a != b && a != c) {
            if (c == d) {
                return c;
            }

            if (a != d && (b == c || b == d)) {
                return b;
            }
        }

        return a;
    }

    private static int linear(
        int a,
        int b,
        int c,
        int d
    ) {
        return (a + b + c + d) / 4;
    }

    private static int packArgb(
        int alpha,
        int red,
        int green,
        int blue
    ) {
        return (alpha << 24)
            | (red << 16)
            | (green << 8)
            | blue;
    }

    private static int alpha(int argb) {
        return argb >>> 24;
    }

    private static int red(int argb) {
        return (argb >>> 16) & 0xFF;
    }

    private static int green(int argb) {
        return (argb >>> 8) & 0xFF;
    }

    private static int blue(int argb) {
        return argb & 0xFF;
    }

    @FunctionalInterface
    private interface TypeFunction {
        int apply(int value);
    }
}
