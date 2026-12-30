package com.NiceMan9018.AetherionCore.aetherion_core.gpu.buffer;

import java.util.Map;
import java.util.TreeMap;
import javax.annotation.Nullable;
import org.lwjgl.opengl.GL15C;
import org.lwjgl.opengl.GL31C;
import org.lwjgl.opengl.GL45C;

/**
 * One GPU buffer holding every chunk mesh of a world, sub-allocated in vertex units. Render thread only.
 *
 * <p>Allocation is first-fit over a free list kept sorted by offset, with neighbours merged on free.
 * When nothing fits the buffer grows by 50 % (or by the request): a new buffer is created, the old
 * contents are copied on the GPU, and {@link #onReallocate} re-points the vertex array. Doing that at once
 * held the next draw up for about 40 ms, so {@link #step} starts before it is full and copies a little per frame.
 */
public final class DeviceArena implements AutoCloseable {
    private static final int GROW_STEP_VERTICES = 1 << 16;
    private static final long STEP_BYTES = 4L << 20;

    private final boolean modern;
    @Nullable
    private final UploadRing ring;
    private final int stride;
    private final TreeMap<Integer, Integer> free = new TreeMap<>();
    private int buffer;
    /** Its real size, which another vertex size may not divide evenly. */
    private long bufferBytes;
    private int obtained;
    private long obtainedBytes;
    private int capacity;
    private int used;
    /** The bigger buffer being filled by {@link #step}, or 0. */
    private int next;
    private long nextBytes;
    private long copied;
    /** OpenGL 3.3: what uploads go through, made at the first one. */
    private int staging33;
    private Runnable onReallocate = () -> {
    };
    private boolean closed;
    /** Bytes held by all open arenas: the pack on/off self-test checks a closed renderer gives its memory back. */
    private static long liveBytes;
    /** Uploads that found the ring full, for the loading measurement. */
    public static int ringFull;
    private static int liveArenas;

    public static long liveBytes() {
        return liveBytes;
    }

    public static int liveArenas() {
        return liveArenas;
    }

    public DeviceArena(boolean modern, @Nullable UploadRing ring, int stride, int initialVertices) {
        this.modern = modern;
        this.ring = ring;
        this.stride = stride;
        this.capacity = roundUp(initialVertices);
        this.buffer = obtain(capacity);
        this.capacity = obtained;
        this.bufferBytes = obtainedBytes;
        free.put(0, capacity);
        liveBytes += capacityBytes();
        liveArenas++;
    }

    public void onReallocate(Runnable action) {
        this.onReallocate = action;
    }

    public int buffer() {
        return buffer;
    }

    public long usedBytes() {
        return (long) used * stride;
    }

    public long capacityBytes() {
        return (long) capacity * stride;
    }

    /** Returns the vertex offset of a new span of {@code count} vertices. */
    public int allocate(int count) {
        int offset = findFit(count);
        if (offset < 0) {
            grow(count);
            offset = findFit(count);
            if (offset < 0) {
                throw new IllegalStateException("Arena grow did not make room for " + count + " vertices");
            }
        }
        used += count;
        return offset;
    }

    public void free(int offset, int count) {
        used -= count;
        int start = offset;
        int length = count;
        Map.Entry<Integer, Integer> below = free.floorEntry(offset);
        if (below != null && below.getKey() + below.getValue() == offset) {
            start = below.getKey();
            length += below.getValue();
            free.remove(below.getKey());
        }
        Integer aboveLength = free.remove(offset + count);
        if (aboveLength != null) {
            length += aboveLength;
        }
        free.put(start, length);
    }

    /** Uploads {@code bytes} from native memory at {@code src} to vertex {@code vertexOffset}. */
    public void upload(int vertexOffset, long src, long bytes) {
        long dstOffset = (long) vertexOffset * stride;
        write(buffer, dstOffset, src, bytes);
        if (next != 0 && dstOffset < copied) {
            write(next, dstOffset, src, bytes); // that part has moved already
        }
    }

    private void write(int target, long dstOffset, long src, long bytes) {
        if (!modern) {
            // Not glBufferSubData into the arena itself: while the GPU draws from it, that held a frame up for 60 ms
            // (NVIDIA, 2026-12-29). The staging buffer gets new storage each time, so nothing waits for it either.
            if (staging33 == 0) {
                staging33 = GL15C.glGenBuffers();
            }
            GL15C.glBindBuffer(GL31C.GL_COPY_READ_BUFFER, staging33);
            GL15C.nglBufferData(GL31C.GL_COPY_READ_BUFFER, bytes, src, GL15C.GL_STREAM_DRAW);
            GL15C.glBindBuffer(GL31C.GL_COPY_READ_BUFFER, 0);
            copy(staging33, target, 0L, dstOffset, bytes);
            return;
        }
        if (ring == null || !ring.copy(target, dstOffset, src, bytes)) {
            ringFull++;
            // The ring's part for this frame is full: through a buffer of its own, which the driver frees after the copy.
            int staging = GL45C.glCreateBuffers();
            GL45C.nglNamedBufferData(staging, bytes, src, GL15C.GL_STREAM_DRAW);
            GL45C.glCopyNamedBufferSubData(staging, target, 0L, dstOffset, bytes);
            GL15C.glDeleteBuffers(staging);
        }
    }

    private void copy(int from, int to, long fromOffset, long toOffset, long bytes) {
        if (modern) {
            GL45C.glCopyNamedBufferSubData(from, to, fromOffset, toOffset, bytes);
            return;
        }
        GL15C.glBindBuffer(GL31C.GL_COPY_READ_BUFFER, from);
        GL15C.glBindBuffer(GL31C.GL_COPY_WRITE_BUFFER, to);
        GL31C.glCopyBufferSubData(GL31C.GL_COPY_READ_BUFFER, GL31C.GL_COPY_WRITE_BUFFER, fromOffset, toOffset, bytes);
        GL15C.glBindBuffer(GL31C.GL_COPY_READ_BUFFER, 0);
        GL15C.glBindBuffer(GL31C.GL_COPY_WRITE_BUFFER, 0);
    }

    /** Once per frame: moves to a bigger buffer in small steps when this one is nearly full. */
    public void step() {
        if (next == 0) {
            if (used > capacity - capacity / 8) {
                next = obtain(roundUp(capacity + capacity / 2));
                nextBytes = obtainedBytes;
                copied = 0L;
            }
            return;
        }
        copyNext(STEP_BYTES);
        if (copied == capacityBytes()) {
            switchToNext();
        }
    }

    private void copyNext(long most) {
        long bytes = Math.min(most, capacityBytes() - copied);
        if (bytes > 0L) {
            copy(buffer, next, copied, copied, bytes);
            copied += bytes;
        }
    }

    private void switchToNext() {
        int oldCapacity = capacity;
        SpareBuffers.give(buffer, bufferBytes, modern);
        buffer = next;
        bufferBytes = nextBytes;
        next = 0;
        extend(oldCapacity, (int) Math.min(Integer.MAX_VALUE, nextBytes / stride));
    }

    private void extend(int oldCapacity, int newCapacity) {
        liveBytes += (long) (newCapacity - oldCapacity) * stride;
        capacity = newCapacity;
        used += newCapacity - oldCapacity;           // free() below subtracts it again
        free(oldCapacity, newCapacity - oldCapacity); // merges with a free tail, if any
        onReallocate.run();
    }

    private int findFit(int count) {
        for (Map.Entry<Integer, Integer> span : free.entrySet()) {
            int length = span.getValue();
            if (length >= count) {
                int offset = span.getKey();
                free.remove(offset);
                if (length > count) {
                    free.put(offset + count, length - count);
                }
                return offset;
            }
        }
        return -1;
    }

    private void grow(int needed) {
        if (next != 0) { // it filled up sooner than the copy went
            int before = capacity;
            copyNext(Long.MAX_VALUE);
            switchToNext();
            if (capacity - before >= needed) {
                return;
            }
        }
        int oldCapacity = capacity;
        int newCapacity = roundUp(Math.max(oldCapacity + oldCapacity / 2, oldCapacity + needed));
        int newBuffer = obtain(newCapacity);
        newCapacity = obtained;
        long oldBytes = (long) oldCapacity * stride;
        copy(buffer, newBuffer, 0L, 0L, oldBytes);
        SpareBuffers.give(buffer, bufferBytes, modern);
        buffer = newBuffer;
        bufferBytes = obtainedBytes;
        extend(oldCapacity, newCapacity);
    }

    /** A spare buffer or a new one for at least this many vertices; {@link #obtained} says for how many. */
    private int obtain(int vertices) {
        SpareBuffers.Spare spare = SpareBuffers.take((long) vertices * stride, modern);
        obtainedBytes = spare == null ? (long) vertices * stride : spare.bytes();
        obtained = (int) Math.min(Integer.MAX_VALUE, obtainedBytes / stride);
        return spare == null ? create(vertices) : spare.id();
    }

    private int create(int vertices) {
        long bytes = (long) vertices * stride;
        if (modern) {
            int id = GL45C.glCreateBuffers();
            // Without GL_DYNAMIC_STORAGE_BIT: with it, NVIDIA's driver moved the whole buffer to system memory at the
            // first draw from it, a frame of 30-40 ms (its message 131186).
            GL45C.glNamedBufferStorage(id, bytes, 0);
            return id;
        }
        int id = GL15C.glGenBuffers();
        GL15C.glBindBuffer(GL31C.GL_COPY_WRITE_BUFFER, id);
        GL15C.glBufferData(GL31C.GL_COPY_WRITE_BUFFER, bytes, GL15C.GL_STATIC_DRAW); // only copies go in: it stays in video memory
        GL15C.glBindBuffer(GL31C.GL_COPY_WRITE_BUFFER, 0);
        return id;
    }

    private static int roundUp(int vertices) {
        return (vertices + GROW_STEP_VERTICES - 1) / GROW_STEP_VERTICES * GROW_STEP_VERTICES;
    }

    @Override
    public void close() {
        if (closed) {
            return;
        }
        closed = true;
        if (staging33 != 0) {
            GL15C.glDeleteBuffers(staging33);
            staging33 = 0;
        }
        if (next != 0) {
            SpareBuffers.give(next, nextBytes, modern);
            next = 0;
        }
        SpareBuffers.give(buffer, bufferBytes, modern);
        free.clear();
        liveBytes -= capacityBytes();
        liveArenas--;
    }
}
