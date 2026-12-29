package com.NiceMan9018.AetherionCore.aetherion_core.particle;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class ParticleSizeTest {
    /** 1080 pixels high, 70 degree vertical FOV: 540 / tan(35 deg) = 771 pixels per block at distance 1. */
    private static final double PIXELS_PER_BLOCK = 540.0 / Math.tan(Math.toRadians(35.0));

    private static boolean tiny(double quadSize, double distance) {
        return ParticleSize.narrowerThan(quadSize, distance * distance, PIXELS_PER_BLOCK, 1.0);
    }

    @Test
    void aFlameIsVisibleAcrossTheUsualParticleRange() {
        // Quad half size 0.075 (a small flame): 1 pixel at 2 x 0.075 x 771 = 116 blocks.
        assertFalse(tiny(0.075, 32.0));
        assertFalse(tiny(0.075, 100.0));
        assertTrue(tiny(0.075, 120.0));
    }

    @Test
    void aVerySmallQuadIsCulledNearby() {
        assertTrue(tiny(0.002, 20.0)); // 0.15 pixels
        assertFalse(tiny(0.02, 20.0)); // 1.5 pixels
    }

    @Test
    void zoomingInMakesParticlesBigger() {
        double zoomed = PIXELS_PER_BLOCK * 4.0; // spyglass-like
        assertTrue(tiny(0.075, 200.0));
        assertFalse(ParticleSize.narrowerThan(0.075, 200.0 * 200.0, zoomed, 1.0));
    }
}
