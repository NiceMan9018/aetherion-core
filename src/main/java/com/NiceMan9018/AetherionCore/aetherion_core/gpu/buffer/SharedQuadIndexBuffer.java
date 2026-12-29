package com.NiceMan9018.AetherionCore.aetherion_core.gpu.buffer;

import java.nio.IntBuffer;
import org.lwjgl.opengl.GL15C;
import org.lwjgl.opengl.GL31C;
import org.lwjgl.system.MemoryUtil;

/**
 * One u32 index buffer with the pattern {@code 0,1,2, 2,3,0} repeated per quad. Every terrain draw
 * uses it from index 0 with a base vertex, so meshes never store indices. The buffer name never
 * changes (it is re-specified when it grows), so vertex arrays bound to it stay valid.
 */
public final class SharedQuadIndexBuffer implements AutoCloseable {
    private final int buffer = GL15C.glGenBuffers();
    private int capacityQuads;

    public int buffer() {
        return buffer;
    }

    /** Makes room for draws of up to {@code quads} quads. */
    public void ensureCapacity(int quads) {
        if (quads <= capacityQuads) {
            return;
        }
        int capacity = Math.max(16384, Integer.highestOneBit(quads - 1) << 1);
        IntBuffer indices = MemoryUtil.memAllocInt(capacity * 6);
        try {
            for (int quad = 0; quad < capacity; quad++) {
                int v = quad * 4;
                indices.put(v).put(v + 1).put(v + 2).put(v + 2).put(v + 3).put(v);
            }
            indices.flip();
            GL15C.glBindBuffer(GL31C.GL_COPY_WRITE_BUFFER, buffer);
            GL15C.glBufferData(GL31C.GL_COPY_WRITE_BUFFER, indices, GL15C.GL_STATIC_DRAW);
            GL15C.glBindBuffer(GL31C.GL_COPY_WRITE_BUFFER, 0);
        } finally {
            MemoryUtil.memFree(indices);
        }
        capacityQuads = capacity;
    }

    @Override
    public void close() {
        GL15C.glDeleteBuffers(buffer);
    }
}
