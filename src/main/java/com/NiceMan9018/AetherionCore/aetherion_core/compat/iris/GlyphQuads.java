package com.NiceMan9018.AetherionCore.aetherion_core.compat.iris;

import java.nio.ByteBuffer;

/**
 * Writes glyph quads in vanilla's text vertex layout (position, color, uv, light: 28 bytes a
 * vertex), the layout of {@code DefaultVertexFormat.POSITION_COLOR_TEX_LIGHTMAP}.
 */
final class GlyphQuads {
    static final int VERTEX_SIZE = 28;

    private GlyphQuads() {
    }

    /** One quad: corners (x1, y1) and (x2, y2) at depth z, ARGB color, uv corners, packed light. */
    static void quad(ByteBuffer buffer, float x1, float y1, float x2, float y2, float z, int argb,
                     float u1, float v1, float u2, float v2, int light) {
        vertex(buffer, x1, y1, z, argb, u1, v1, light);
        vertex(buffer, x1, y2, z, argb, u1, v2, light);
        vertex(buffer, x2, y2, z, argb, u2, v2, light);
        vertex(buffer, x2, y1, z, argb, u2, v1, light);
    }

    private static void vertex(ByteBuffer buffer, float x, float y, float z, int argb, float u, float v, int light) {
        buffer.putFloat(x).putFloat(y).putFloat(z);
        buffer.put((byte) (argb >> 16)).put((byte) (argb >> 8)).put((byte) argb).put((byte) (argb >>> 24));
        buffer.putFloat(u).putFloat(v);
        buffer.putShort((short) (light & 0xFFFF)).putShort((short) (light >>> 16));
    }
}
