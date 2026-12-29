package com.NiceMan9018.AetherionCore.aetherion_core.material;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class OpaqueSpriteTest {
    private static boolean scan(int lastPixel) {
        // Two frames of 16x16, one above the other.
        return OpaqueSprite.scan(16, 32, (x, y) -> x == 15 && y == 31 ? lastPixel : 0xFF336699);
    }

    @Test
    void onlyFullAlphaEverywhereIsOpaque() {
        assertTrue(scan(0xFF000000));
        assertFalse(scan(0x00336699), "a hole in the last frame");
        assertFalse(scan(0xFE336699), "slightly see-through");
    }
}
