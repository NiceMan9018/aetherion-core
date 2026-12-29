package com.NiceMan9018.AetherionCore.aetherion_core.particle;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

class ParticleDistanceTest {
    private static float at(double blocks, int limit, boolean translucent) {
        return ParticleDistance.factor(blocks * blocks, limit, translucent);
    }

    @Test
    void noLimitDrawsEverything() {
        assertEquals(1.0F, at(10_000.0, 0, true));
        assertEquals(1.0F, at(10_000.0, 0, false));
    }

    @Test
    void beyondTheLimitIsNotDrawn() {
        assertEquals(0.0F, at(32.0, 32, true));
        assertEquals(0.0F, at(40.0, 32, false));
    }

    @Test
    void opaqueParticlesAreCutNotFaded() {
        assertEquals(1.0F, at(31.9, 32, false));
    }

    @Test
    void translucentParticlesFadeOverTheLastFifth() {
        // 32 blocks: band 6.4, fading from 25.6.
        assertEquals(1.0F, at(25.0, 32, true));
        assertEquals(0.5F, at(28.8, 32, true), 1.0e-4F);
        assertEquals(0.0F, at(32.0, 32, true));
        // 16 blocks: the band is at least 4 (from 12).
        assertEquals(1.0F, at(11.9, 16, true));
        assertEquals(0.5F, at(14.0, 16, true), 1.0e-4F);
    }
}
