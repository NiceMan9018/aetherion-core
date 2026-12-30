package com.NiceMan9018.AetherionCore.aetherion_core.gpu.buffer;

import com.NiceMan9018.AetherionCore.aetherion_core.AetherionConfig;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.logging.LogUtils;
import org.lwjgl.opengl.GL;
import org.slf4j.Logger;

/**
 * Phase 7.4b: vanilla's immediate draws (every {@code BufferUploader} draw: entities, block entities,
 * items, text, particles, GUI) read their vertices and sorted indices straight from a
 * {@link StreamRing} instead of a {@code glBufferData} per batch, which re-specified the format's
 * buffer every time (a driver allocation, and a copy the driver must keep until the GPU is done).
 * Tier A (OpenGL 4.5) only: the vertex array's buffer bindings are moved per draw with one
 * {@code glBindVertexBuffers}; on tier B and with the option off vanilla's upload runs unchanged.
 * Render thread only.
 */
public final class ImmediateUploads {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final long FIRST_SEGMENT_BYTES = 4L << 20;
    private static final long MAX_SEGMENT_BYTES = 64L << 20;

    private static StreamRing ring;
    private static boolean failed;
    private static Boolean gl45;

    /** Draws whose data went through the ring, and draws that fell back to vanilla's upload (ring full). */
    public static long streamedDraws;
    public static long fallbackDraws;
    /** Draws with their own (sorted) indices in the ring. */
    public static long ringIndexDraws;

    /** Implemented by {@code VertexBuffer} (mixin): marks a format's immediate-draw buffer. */
    public interface Immediate {
        void aetherion$markImmediate();
    }

    private ImmediateUploads() {
    }

    /** Whether the next upload should stream. */
    public static boolean active() {
        if (!AetherionConfig.streamedUploads || AetherionConfig.forceCompatBackend || failed) {
            return false;
        }
        if (gl45 == null) {
            gl45 = GL.getCapabilities().OpenGL45 && com.NiceMan9018.AetherionCore.aetherion_core.core.MappedMemory.works();
        }
        return gl45;
    }

    /** The ring, created on first use; null if it could not be created (then streaming stays off). */
    public static StreamRing ring() {
        if (ring == null && !failed) {
            try {
                ring = new StreamRing(FIRST_SEGMENT_BYTES, MAX_SEGMENT_BYTES);
            } catch (RuntimeException e) {
                failed = true;
                LOGGER.warn("[Aetherion] streamed uploads disabled: {}", e.toString());
            }
        }
        return ring;
    }

    /** End of a frame: fences what the frame wrote (called before the buffer swap). */
    public static void endFrame() {
        RenderSystem.assertOnRenderThread();
        if (ring != null) {
            int grows = ring.grows();
            ring.endFrame();
            if (ring.grows() != grows) {
                LOGGER.info("[Aetherion] stream ring grown to {} MiB a frame", ring.segmentBytes() >> 20);
            }
        }
    }

    public static String describe() {
        return ring == null ? "off" : String.format(java.util.Locale.ROOT, "%d MiB/frame, peak %.1f MiB",
                ring.segmentBytes() >> 20, ring.peakFrameBytes() / 1048576.0);
    }
}
