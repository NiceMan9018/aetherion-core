package com.NiceMan9018.AetherionCore.aetherion_core.gpu.buffer;

import com.NiceMan9018.AetherionCore.aetherion_core.core.frame.FrameSync;
import org.lwjgl.opengl.GL15C;
import org.lwjgl.opengl.GL30C;
import org.lwjgl.opengl.GL44C;
import org.lwjgl.opengl.GL45C;
import org.lwjgl.system.MemoryUtil;

/**
 * Tier A staging: one persistently mapped, coherent buffer split into {@link FrameSync#SEGMENTS}
 * segments. Mesh data is copied into the current frame's segment with {@code memCopy}, then moved
 * into the destination buffer on the GPU with {@code glCopyNamedBufferSubData}. No mapping or driver
 * allocation per upload.
 */
public final class UploadRing implements AutoCloseable {
    private static final int FLAGS = GL30C.GL_MAP_WRITE_BIT | GL44C.GL_MAP_PERSISTENT_BIT | GL44C.GL_MAP_COHERENT_BIT;

    private final FrameSync sync;
    private final long segmentBytes;
    private final int buffer;
    private final long address;
    private int currentSegment = -1;
    private long used;

    public UploadRing(FrameSync sync, long segmentBytes) {
        this.sync = sync;
        this.segmentBytes = segmentBytes;
        this.buffer = GL45C.glCreateBuffers();
        long total = segmentBytes * FrameSync.SEGMENTS;
        GL45C.glNamedBufferStorage(buffer, total, FLAGS);
        this.address = GL45C.nglMapNamedBufferRange(buffer, 0L, total, FLAGS);
        if (address == 0L) {
            GL15C.glDeleteBuffers(buffer);
            throw new IllegalStateException("Could not map the upload ring");
        }
    }

    /**
     * Copies {@code bytes} from {@code src} into {@code dst} at {@code dstOffset}. Returns false when this
     * frame's segment is full; the caller then uploads directly.
     */
    public boolean copy(int dst, long dstOffset, long src, long bytes) {
        int segment = sync.segment();
        if (segment != currentSegment) {
            sync.awaitCurrent();
            currentSegment = segment;
            used = 0L;
        }
        sync.markWritten();
        if (used + bytes > segmentBytes) {
            return false;
        }
        long offset = segment * segmentBytes + used;
        MemoryUtil.memCopy(src, address + offset, bytes);
        GL45C.glCopyNamedBufferSubData(buffer, dst, offset, dstOffset, bytes);
        used += (bytes + 15L) & ~15L;
        return true;
    }

    @Override
    public void close() {
        GL45C.glUnmapNamedBuffer(buffer);
        GL15C.glDeleteBuffers(buffer);
    }
}
