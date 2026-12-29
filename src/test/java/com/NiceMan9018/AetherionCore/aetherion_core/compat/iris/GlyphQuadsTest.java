package com.NiceMan9018.AetherionCore.aetherion_core.compat.iris;

import org.junit.jupiter.api.Test;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

import static org.junit.jupiter.api.Assertions.assertEquals;

class GlyphQuadsTest {
    /** A glyph quad becomes 4 vertices of position, RGBA color bytes, uv and two light shorts (28 bytes each). */
    @Test
    void glyphQuadLayout() {
        ByteBuffer b = ByteBuffer.allocateDirect(4 * GlyphQuads.VERTEX_SIZE).order(ByteOrder.nativeOrder());
        GlyphQuads.quad(b, 1, 2, 3, 4, 5, 0x80FF4020, 0.25F, 0.5F, 0.75F, 1.0F, 0x00F000A0);
        assertEquals(4 * 28, b.position());
        float[][] corners = {{1, 2, 0.25F, 0.5F}, {1, 4, 0.25F, 1.0F}, {3, 4, 0.75F, 1.0F}, {3, 2, 0.75F, 0.5F}};
        for (int v = 0; v < 4; v++) {
            int o = v * 28;
            assertEquals(corners[v][0], b.getFloat(o));
            assertEquals(corners[v][1], b.getFloat(o + 4));
            assertEquals(5.0F, b.getFloat(o + 8));
            assertEquals((byte) 0xFF, b.get(o + 12)); // red
            assertEquals((byte) 0x40, b.get(o + 13)); // green
            assertEquals((byte) 0x20, b.get(o + 14)); // blue
            assertEquals((byte) 0x80, b.get(o + 15)); // alpha
            assertEquals(corners[v][2], b.getFloat(o + 16));
            assertEquals(corners[v][3], b.getFloat(o + 20));
            assertEquals((short) 0x00A0, b.getShort(o + 24)); // block light
            assertEquals((short) 0x00F0, b.getShort(o + 26)); // sky light
        }
    }
}
