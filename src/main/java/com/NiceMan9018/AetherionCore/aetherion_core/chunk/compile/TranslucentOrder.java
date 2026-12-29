package com.NiceMan9018.AetherionCore.aetherion_core.chunk.compile;

import java.util.Arrays;
import org.lwjgl.system.MemoryUtil;

/**
 * Back-to-front quad ordering for translucent geometry. Keys pack the squared distance (a non-negative
 * float, so its raw bits sort like the value) above the quad index, so one primitive sort orders the
 * quads with no boxing and no allocation.
 */
public final class TranslucentOrder {
    /** Self-test negative control (7.5): writes front to back, so the audit must report every section. */
    public static volatile boolean frontToBackForTest;

    private TranslucentOrder() {
    }

    /**
     * @param quadBytes bytes per quad (four vertices of the format in use)
     * @param keys      scratch array of at least {@code quads} entries
     */
    public static void sort(long src, float[] centroids, int quads, long dst, float cx, float cy, float cz, long[] keys,
                            int quadBytes) {
        for (int i = 0; i < quads; i++) {
            float dx = centroids[i * 3] - cx;
            float dy = centroids[i * 3 + 1] - cy;
            float dz = centroids[i * 3 + 2] - cz;
            float distance = dx * dx + dy * dy + dz * dz;
            keys[i] = (long) Float.floatToRawIntBits(distance) << 32 | i;
        }
        Arrays.sort(keys, 0, quads);
        long out = dst;
        boolean reversed = frontToBackForTest;
        for (int i = quads - 1; i >= 0; i--, out += quadBytes) {
            int quad = (int) keys[reversed ? quads - 1 - i : i];
            MemoryUtil.memCopy(src + (long) quad * quadBytes, out, quadBytes);
        }
    }
}
