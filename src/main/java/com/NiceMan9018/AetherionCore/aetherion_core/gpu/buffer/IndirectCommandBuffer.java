package com.NiceMan9018.AetherionCore.aetherion_core.gpu.buffer;

import org.lwjgl.opengl.GL15C;
import org.lwjgl.opengl.GL45C;
import org.lwjgl.system.MemoryUtil;

/**
 * Tier A: {@code DrawElementsIndirectCommand}s for {@code glMultiDrawElementsIndirect}, in a GPU buffer
 * that is rewritten only when the frame's commands change (most frames reuse them). The driver
 * handles synchronisation of the rewrite, so no fence query is needed per frame, which on threaded
 * drivers would force a sync with the driver thread.
 */
public final class IndirectCommandBuffer implements AutoCloseable {
    public static final int COMMAND_BYTES = 20;

    private final int buffer = GL45C.glCreateBuffers();
    private long scratch;
    private int capacity;

    public int buffer() {
        return buffer;
    }

    /** Uploads {count[i], 1, 0, baseVertex[i], 0} for every command; draws then use byte offsets from 0. */
    public void write(long counts, long baseVertices, int count) {
        if (count > capacity) {
            capacity = Math.max(count, capacity * 2);
            scratch = MemoryUtil.nmemRealloc(scratch, (long) capacity * COMMAND_BYTES);
        }
        long dst = scratch;
        for (int i = 0; i < count; i++, dst += COMMAND_BYTES) {
            MemoryUtil.memPutInt(dst, MemoryUtil.memGetInt(counts + 4L * i));
            MemoryUtil.memPutInt(dst + 4, 1);
            MemoryUtil.memPutInt(dst + 8, 0);
            MemoryUtil.memPutInt(dst + 12, MemoryUtil.memGetInt(baseVertices + 4L * i));
            MemoryUtil.memPutInt(dst + 16, 0);
        }
        long bytes = (long) count * COMMAND_BYTES;
        GL45C.nglNamedBufferData(buffer, bytes, 0L, GL15C.GL_STREAM_DRAW); // orphan the old storage
        GL45C.nglNamedBufferSubData(buffer, 0L, bytes, scratch);
    }

    @Override
    public void close() {
        GL15C.glDeleteBuffers(buffer);
        MemoryUtil.nmemFree(scratch);
        scratch = 0L;
    }
}
