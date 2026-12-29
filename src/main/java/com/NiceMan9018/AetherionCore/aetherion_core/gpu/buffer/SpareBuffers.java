package com.NiceMan9018.AetherionCore.aetherion_core.gpu.buffer;

import java.util.ArrayDeque;
import java.util.Iterator;
import javax.annotation.Nullable;
import org.lwjgl.opengl.GL15C;

/**
 * Terrain buffers no arena needs at the moment, kept for a while for the next one. Deleting one gives its
 * video memory back at once, which takes the driver 5-25 ms however long the GPU has been done with it
 * (measured on NVIDIA, 2026-12-25), and worlds open, grow and close all the time around portals. Render thread only.
 */
public final class SpareBuffers {
    /** All of them together; beyond that the oldest go sooner. */
    private static final long MAX_BYTES = 256L << 20;
    private static final long KEEP_NANOS = 30_000_000_000L;
    /** Over the limit: not at once, as buffers come in while worlds change, when a stutter shows most. */
    private static final long KEEP_OVER_LIMIT_NANOS = 3_000_000_000L;
    private static final long BETWEEN_DELETES_NANOS = 500_000_000L;

    record Spare(int id, long bytes, boolean immutable, long since) {
    }

    private static final ArrayDeque<Spare> spares = new ArrayDeque<>(); // oldest first
    private static long total;
    private static long lastDelete;
    /** Counters for profiling and the self-tests. */
    public static int reused;
    public static int deleted;

    private SpareBuffers() {
    }

    static void give(int id, long bytes, boolean immutable) {
        spares.add(new Spare(id, bytes, immutable, System.nanoTime()));
        total += bytes;
    }

    /** The smallest one that holds {@code bytes}, or null. Its old contents are still in it. */
    @Nullable
    static Spare take(long bytes, boolean immutable) {
        Spare best = null;
        for (Spare spare : spares) {
            if (spare.immutable == immutable && spare.bytes >= bytes && (best == null || spare.bytes < best.bytes)) {
                best = spare;
            }
        }
        if (best != null) {
            for (Iterator<Spare> it = spares.iterator(); it.hasNext(); ) {
                if (it.next() == best) {
                    it.remove();
                    break;
                }
            }
            total -= best.bytes;
            reused++;
        }
        return best;
    }

    /** Once per frame: one that nobody wanted for a while goes, with a pause before the next. */
    public static void endFrame() {
        Spare oldest = spares.peek();
        if (oldest == null) {
            return;
        }
        long now = System.nanoTime();
        if (now - oldest.since > (total > MAX_BYTES ? KEEP_OVER_LIMIT_NANOS : KEEP_NANOS) && now - lastDelete > BETWEEN_DELETES_NANOS) {
            deleteOldest();
            lastDelete = now;
        }
    }

    public static long bytes() {
        return total;
    }

    private static void deleteOldest() {
        Spare spare = spares.remove();
        total -= spare.bytes;
        deleted++;
        GL15C.glDeleteBuffers(spare.id);
    }
}
