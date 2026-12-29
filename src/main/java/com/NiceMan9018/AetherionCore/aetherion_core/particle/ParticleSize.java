package com.NiceMan9018.AetherionCore.aetherion_core.particle;

/** Particle culling P.4: a quad's width on screen (no game classes: unit-tested). */
public final class ParticleSize {
    private ParticleSize() {
    }

    /**
     * Whether a camera-facing quad of half size {@code quadSize} at squared distance
     * {@code distanceSq} is narrower on screen than {@code minPixels}: its width is
     * {@code 2 × quadSize × pixelsPerBlock ÷ distance}, compared squared (no square root).
     */
    public static boolean narrowerThan(double quadSize, double distanceSq, double pixelsPerBlock, double minPixels) {
        double width = 2.0 * quadSize * pixelsPerBlock;
        return width * width < minPixels * minPixels * distanceSq;
    }
}
