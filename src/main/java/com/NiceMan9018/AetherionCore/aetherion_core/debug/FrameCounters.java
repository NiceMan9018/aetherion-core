package com.NiceMan9018.AetherionCore.aetherion_core.debug;

/**
 * Per-frame draw counters and vanilla buffer bytes for the benchmark (render thread only).
 * Vanilla's draws all go through {@code VertexBuffer.draw} (chunk sections in vanilla mode, sky,
 * clouds, entities, particles, GUI); Aetherion's terrain draws are counted in TerrainRenderer.
 */
public final class FrameCounters {
    /** {@code VertexBuffer.draw} calls since the last reset. */
    public static long vanillaDraws;
    /** Bytes in all live {@code VertexBuffer}s (vertex + own index buffers; shared sequential index buffers not included). */
    public static long vanillaBufferBytes;

    private FrameCounters() {
    }
}
