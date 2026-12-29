package com.NiceMan9018.AetherionCore.aetherion_core.material;

import com.mojang.blaze3d.platform.NativeImage;

/**
 * Mipmap colours of block textures (B21). Vanilla averages alpha through its gamma curve and drops the
 * low values, so cutout textures turn into solid squares or vanish with distance. Here colours are
 * averaged in linear light, weighted by alpha, and alpha itself is a plain average, except that a pixel
 * beside an empty one keeps a quarter of its alpha: thin shapes stay thin under the 0.1 alpha test.
 * The same rule as Iris and Sodium use, which shader packs are made against. Pixels are ABGR.
 */
public final class SpriteMipmaps {
    private static final int STEPS = 1 << 14;
    private static final float[] TO_LINEAR = new float[256];
    private static final byte[] TO_SRGB = new byte[STEPS + 1];

    static {
        for (int i = 0; i < 256; i++) {
            double c = i / 255.0;
            TO_LINEAR[i] = (float) (c <= 0.04045 ? c / 12.92 : Math.pow((c + 0.055) / 1.055, 2.4));
        }
        for (int i = 0; i <= STEPS; i++) {
            double l = (double) i / STEPS;
            TO_SRGB[i] = (byte) Math.round(255.0 * (l <= 0.0031308 ? l * 12.92 : 1.055 * Math.pow(l, 1.0 / 2.4) - 0.055));
        }
    }

    private SpriteMipmaps() {
    }

    /** One pixel of the next level from four (two rows of two). */
    public static int blend(int a, int b, int c, int d) {
        return blend(blend(a, b), blend(c, d));
    }

    static int blend(int a, int b) {
        int alphaA = a >>> 24;
        int alphaB = b >>> 24;
        if (alphaA != alphaB && (alphaA == 0 || alphaB == 0)) {
            int seen = alphaA == 0 ? b : a;
            return seen & 0xFFFFFF | (seen >>> 26) << 24;
        }
        float weight = alphaA == alphaB ? 0.5F : (float) alphaA / (alphaA + alphaB);
        int out = (alphaA + alphaB >> 1) << 24;
        for (int shift = 0; shift < 24; shift += 8) {
            float linear = TO_LINEAR[a >>> shift & 0xFF] * weight + TO_LINEAR[b >>> shift & 0xFF] * (1.0F - weight);
            out |= toSrgb(linear) << shift;
        }
        return out;
    }

    /**
     * Gives fully transparent pixels the texture's average colour (alpha stays 0): sampling between a level
     * and the next mixes their colours, and the black most textures hide there would darken the edges.
     */
    public static void fillTransparent(NativeImage image) {
        double red = 0.0;
        double green = 0.0;
        double blue = 0.0;
        long total = 0L;
        boolean empty = false;
        int width = image.getWidth();
        int height = image.getHeight();
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                int color = image.getPixelRGBA(x, y);
                int alpha = color >>> 24;
                empty |= alpha == 0;
                red += TO_LINEAR[color & 0xFF] * alpha;
                green += TO_LINEAR[color >>> 8 & 0xFF] * alpha;
                blue += TO_LINEAR[color >>> 16 & 0xFF] * alpha;
                total += alpha;
            }
        }
        if (!empty || total == 0L) {
            return;
        }
        int average = toSrgb((float) (red / total)) | toSrgb((float) (green / total)) << 8 | toSrgb((float) (blue / total)) << 16;
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                if (image.getPixelRGBA(x, y) >>> 24 == 0) {
                    image.setPixelRGBA(x, y, average);
                }
            }
        }
    }

    private static int toSrgb(float linear) {
        return TO_SRGB[Math.min(STEPS, Math.round(linear * STEPS))] & 0xFF;
    }
}
