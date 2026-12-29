package com.NiceMan9018.AetherionCore.aetherion_core.chunk.compile;

import org.lwjgl.system.MemoryUtil;

/** A growable off-heap byte buffer owned by one mesh worker; reset per section, never freed while in use. */
final class NativeBuffer {
    long address;
    long capacity;
    long position;

    NativeBuffer(long initialCapacity) {
        address = MemoryUtil.nmemAlloc(initialCapacity);
        capacity = initialCapacity;
    }

    /** Returns the address of {@code bytes} newly reserved bytes. */
    long reserve(long bytes) {
        if (position + bytes > capacity) {
            long next = Math.max(capacity * 2, position + bytes);
            address = MemoryUtil.nmemRealloc(address, next);
            if (address == 0L) {
                throw new OutOfMemoryError("Mesh buffer of " + next + " bytes");
            }
            capacity = next;
        }
        long at = address + position;
        position += bytes;
        return at;
    }

    void reset() {
        position = 0L;
    }

    void free() {
        MemoryUtil.nmemFree(address);
        address = 0L;
        capacity = 0L;
        position = 0L;
    }
}
