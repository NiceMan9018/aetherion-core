package com.NiceMan9018.AetherionCore.aetherion_core.gpu.buffer;

import com.NiceMan9018.AetherionCore.aetherion_core.core.frame.FrameSync;
import org.lwjgl.opengl.GL15C;
import org.lwjgl.opengl.GL30C;
import org.lwjgl.opengl.GL44C;
import org.lwjgl.opengl.GL45C;

/**
 * Tier A streaming memory that draws read directly (Phase 7.4b): one persistently mapped, coherent
 * buffer split into {@link FrameSync#SEGMENTS} segments, written front to back within a frame. A
 * segment is reused only after the fence placed when it was last used has signalled, so writes never
 * wait on the driver and never orphan a buffer. When a frame needs more than a segment holds,
 * {@link #reserve} refuses (the caller falls back to its own upload) and the next frame gets a
 * buffer twice the size. The buffer name changes when it grows: read {@link #buffer()} per draw.
 */
public final class StreamRing implements AutoCloseable {
    private static final int FLAGS = GL30C.GL_MAP_WRITE_BIT | GL44C.GL_MAP_PERSISTENT_BIT | GL44C.GL_MAP_COHERENT_BIT;

    private final FrameSync sync = new FrameSync();
    private final long maxSegmentBytes;
    private long segmentBytes;
    private int buffer;
    private long address;
    private int currentSegment = -1;
    private long used;
    /** Bytes asked for this frame, including refused ones: the size the next segment must hold. */
    private long wanted;
    private long peak;
    private int grows;

    public StreamRing(long segmentBytes, long maxSegmentBytes) {
        this.maxSegmentBytes = maxSegmentBytes;
        allocate(segmentBytes);
    }

    private void allocate(long bytes) {
        segmentBytes = bytes;
        buffer = GL45C.glCreateBuffers();
        long total = segmentBytes * FrameSync.SEGMENTS;
        GL45C.glNamedBufferStorage(buffer, total, FLAGS);
        address = GL45C.nglMapNamedBufferRange(buffer, 0L, total, FLAGS);
        if (address == 0L) {
            GL15C.glDeleteBuffers(buffer);
            buffer = 0;
            throw new IllegalStateException("Could not map the stream ring");
        }
        currentSegment = -1;
        used = 0L;
    }

    /** The GL buffer that offsets from {@link #reserve} refer to. */
    public int buffer() {
        return buffer;
    }

    /**
     * Reserves {@code bytes} in this frame's segment, starting at a multiple of {@code align} (a power
     * of two). Returns the offset in {@link #buffer()}, or -1 when the segment is full.
     */
    public long reserve(long bytes, long align) {
        int segment = sync.segment();
        if (segment != currentSegment) {
            sync.awaitCurrent();
            currentSegment = segment;
            used = 0L;
        }
        long start = (used + align - 1L) & -align;
        wanted = Math.max(wanted, start + bytes);
        if (start + bytes > segmentBytes) {
            return -1L;
        }
        sync.markWritten();
        used = start + bytes;
        return segment * segmentBytes + start;
    }

    /** Where offset {@code offset} of {@link #buffer()} is mapped. */
    public long address(long offset) {
        return address + offset;
    }

    /**
     * End of a frame (after its last draw): fences the frame's segment and, when the frame asked for
     * more than a segment, replaces the buffer with a larger one. The old buffer is deleted at once;
     * GL keeps it alive until the commands that read it are done.
     */
    public void endFrame() {
        peak = Math.max(peak, wanted);
        sync.advance();
        if (wanted > segmentBytes && segmentBytes < maxSegmentBytes) {
            long next = segmentBytes;
            while (next < wanted && next < maxSegmentBytes) {
                next *= 2L;
            }
            release();
            allocate(Math.min(next, maxSegmentBytes));
            grows++;
        }
        wanted = 0L;
    }

    public long segmentBytes() {
        return segmentBytes;
    }

    /** The most bytes one frame asked for. */
    public long peakFrameBytes() {
        return peak;
    }

    public int grows() {
        return grows;
    }

    private void release() {
        if (buffer != 0) {
            GL45C.glUnmapNamedBuffer(buffer);
            GL15C.glDeleteBuffers(buffer);
            buffer = 0;
            address = 0L;
        }
    }

    @Override
    public void close() {
        release();
        sync.close();
    }
}
