package com.NiceMan9018.AetherionCore.aetherion_core.core.frame;

import org.lwjgl.opengl.GL32C;

/**
 * Three-deep fence ring for buffers the CPU writes while the GPU may still read older frames
 * (upload ring, indirect commands). Each frame writes only into segment {@link #segment()}; before a
 * segment is reused, the fence placed when it was last used must have signalled.
 */
public final class FrameSync implements AutoCloseable {
    public static final int SEGMENTS = 3;
    private static final long WAIT_NANOS = 1_000_000_000L;

    private final long[] fences = new long[SEGMENTS];
    private int segment;
    private boolean written;

    public int segment() {
        return segment;
    }

    /**
     * Called once at the start of a frame: fences the previous frame's segment and moves on. It does not
     * wait; a writer calls {@link #awaitCurrent()} before its first write into the new segment, so frames
     * that write nothing never query a fence.
     */
    public void advance() {
        if (!written) {
            return; // nothing was written this frame: no fence, and the segment can be used again next frame
        }
        written = false;
        if (fences[segment] != 0L) {
            GL32C.glDeleteSync(fences[segment]);
        }
        fences[segment] = GL32C.glFenceSync(GL32C.GL_SYNC_GPU_COMMANDS_COMPLETE, 0);
        segment = (segment + 1) % SEGMENTS;
    }

    /** Waits until the GPU is done with the current segment's previous use. */
    public void awaitCurrent() {
        await(segment);
    }

    /** Records that the current segment was written this frame, so it gets a fence at the frame's end. */
    public void markWritten() {
        written = true;
    }

    /** Waits until the GPU has finished with every segment (before a ring is reallocated). */
    public void awaitAll() {
        for (int i = 0; i < SEGMENTS; i++) {
            await(i);
        }
    }

    private void await(int index) {
        long fence = fences[index];
        if (fence == 0L) {
            return;
        }
        // Usually already signalled: check without forcing a flush of the command stream.
        int quick = GL32C.glClientWaitSync(fence, 0, 0L);
        if (quick == GL32C.GL_ALREADY_SIGNALED || quick == GL32C.GL_CONDITION_SATISFIED) {
            GL32C.glDeleteSync(fence);
            fences[index] = 0L;
            return;
        }
        while (true) {
            int status = GL32C.glClientWaitSync(fence, GL32C.GL_SYNC_FLUSH_COMMANDS_BIT, WAIT_NANOS);
            if (status == GL32C.GL_ALREADY_SIGNALED || status == GL32C.GL_CONDITION_SATISFIED || status == GL32C.GL_WAIT_FAILED) {
                break;
            }
        }
        GL32C.glDeleteSync(fence);
        fences[index] = 0L;
    }

    @Override
    public void close() {
        for (int i = 0; i < SEGMENTS; i++) {
            if (fences[i] != 0L) {
                GL32C.glDeleteSync(fences[i]);
                fences[i] = 0L;
            }
        }
    }
}
