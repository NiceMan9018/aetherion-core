package com.NiceMan9018.AetherionCore.aetherion_core.shader.pbr;

/**
 * Mipmap colours of normal and specular maps. Vanilla's rule (gamma-correct, transparent pixels left
 * out) is for pictures; these channels are plain numbers. labPBR's specular map also packs different
 * meanings into one channel by value range, which must not be averaged into each other.
 */
public final class PbrMipmaps {
    private PbrMipmaps() {
    }

    /** The average of four pixels, channel by channel. */
    public static int average(int a, int b, int c, int d) {
        int out = 0;
        for (int shift = 0; shift < 32; shift += 8) {
            int sum = (a >>> shift & 0xFF) + (b >>> shift & 0xFF) + (c >>> shift & 0xFF) + (d >>> shift & 0xFF);
            out |= sum / 4 << shift;
        }
        return out;
    }

    /** Four pixels (ABGR, as in NativeImage) of a labPBR specular map. */
    public static int labPbrSpecular(int a, int b, int c, int d) {
        int out = 0;
        for (int channel = 0; channel < 4; channel++) {
            int shift = channel * 8;
            out |= sameKind(channel, a >>> shift & 0xFF, b >>> shift & 0xFF, c >>> shift & 0xFF, d >>> shift & 0xFF) << shift;
        }
        return out;
    }

    /** The average of the values that share the most common meaning (the first one's on a tie). */
    private static int sameKind(int channel, int... values) {
        int bestCount = 0;
        int bestSum = 0;
        for (int candidate : values) {
            int kind = kind(channel, candidate);
            int count = 0;
            int sum = 0;
            for (int value : values) {
                if (kind(channel, value) == kind) {
                    count++;
                    sum += value;
                }
            }
            if (count > bestCount) {
                bestCount = count;
                bestSum = sum;
            }
        }
        return bestSum / bestCount;
    }

    /**
     * What a value means in labPBR: green up to 229 is reflectance, each value above a metal; blue up to 64
     * is porosity, above it subsurface scattering; alpha up to 254 is emission, 255 none.
     */
    private static int kind(int channel, int value) {
        return switch (channel) {
            case 1 -> value < 230 ? 0 : value;
            case 2 -> value < 65 ? 0 : 1;
            case 3 -> value < 255 ? 0 : 1;
            default -> 0;
        };
    }
}
