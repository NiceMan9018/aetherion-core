package com.NiceMan9018.AetherionCore.aetherion_core.material;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

class SpriteMipmapsTest {
    @Test
    void equalPixelsStay() {
        for (int c : new int[] {0xFF000000, 0xFF3C7A12, 0x80FFFFFF, 0xFF010203, 0}) {
            assertEquals(c, SpriteMipmaps.blend(c, c, c, c));
        }
    }

    @Test
    void emptyNeighbourLeavesAQuarterOfTheAlphaAndTheColour() {
        assertEquals(0x3F3C7A12, SpriteMipmaps.blend(0xFF3C7A12, 0x00FFFFFF));
        assertEquals(0x0F3C7A12, SpriteMipmaps.blend(0, 0xFF3C7A12, 0, 0)); // below the 0.1 alpha test
        assertEquals(0x3F3C7A12, SpriteMipmaps.blend(0xFF3C7A12, 0, 0xFF3C7A12, 0));
    }

    @Test
    void averagesInLinearLightWeightedByAlpha() {
        assertEquals(0xFFBCBCBC, SpriteMipmaps.blend(0xFF000000, 0xFFFFFFFF));
        // white at three times black's alpha: three quarters of the light
        assertEquals(0x80E1E1E1, SpriteMipmaps.blend(0x40000000, 0xC0FFFFFF));
    }
}
