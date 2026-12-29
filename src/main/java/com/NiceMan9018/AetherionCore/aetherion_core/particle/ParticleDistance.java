package com.NiceMan9018.AetherionCore.aetherion_core.particle;

/** Particle culling P.2: how much of a particle is drawn at a distance (no game classes: unit-tested). */
public final class ParticleDistance {
    /** The fade band: the last fifth of the distance, at least this many blocks. */
    public static final double MIN_BAND = 4.0;

    private ParticleDistance() {
    }

    /**
     * 0 beyond {@code limit} blocks (not drawn), else 1, except that see-through particles fade
     * linearly to 0 over the last fifth of the distance (at least {@value #MIN_BAND} blocks).
     * {@code limit <= 0} is no limit.
     */
    public static float factor(double distanceSq, int limit, boolean translucent) {
        if (limit <= 0) {
            return 1.0F;
        }
        if (distanceSq >= (double) limit * limit) {
            return 0.0F;
        }
        if (!translucent) {
            return 1.0F;
        }
        double band = Math.max(MIN_BAND, limit * 0.2);
        double start = Math.max(0.0, limit - band);
        if (distanceSq <= start * start) {
            return 1.0F;
        }
        return (float) Math.clamp((limit - Math.sqrt(distanceSq)) / band, 0.0, 1.0);
    }
}
