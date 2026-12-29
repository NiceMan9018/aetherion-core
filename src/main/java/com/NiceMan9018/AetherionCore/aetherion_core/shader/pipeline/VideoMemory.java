package com.NiceMan9018.AetherionCore.aetherion_core.shader.pipeline;

import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL11C;
import org.lwjgl.opengl.GLCapabilities;

/**
 * SB.3: free video memory, as the driver reports it: {@code GL_NVX_gpu_memory_info} (NVIDIA) or
 * {@code GL_ATI_meminfo} (AMD, Mesa's radeonsi). Other drivers (Intel, Apple) report nothing: -1.
 * NVIDIA's driver does not fail an allocation larger than what is free; it moves memory to the
 * system's, where a pack's buffers run far slower, so a large request is checked against this first.
 * Render thread only.
 */
public final class VideoMemory {
    private static final int NVX_CURRENT_AVAILABLE_KIB = 0x9049;
    private static final int ATI_VBO_FREE_MEMORY = 0x87FB;
    /** Self-test: when not negative, the free bytes reported instead of the driver's. */
    public static volatile long availableOverrideForTest = -1L;

    private VideoMemory() {
    }

    /** Free video memory in bytes, or -1 if the driver does not say. */
    public static long availableBytes() {
        long override = availableOverrideForTest;
        if (override >= 0L) {
            return override;
        }
        GLCapabilities caps = GL.getCapabilities();
        while (GL11C.glGetError() != GL11C.GL_NO_ERROR) {
            // earlier errors are not this query's
        }
        long kib = -1L;
        if (caps.GL_NVX_gpu_memory_info) {
            kib = GL11C.glGetInteger(NVX_CURRENT_AVAILABLE_KIB);
        } else if (caps.GL_ATI_meminfo) {
            int[] values = new int[4]; // total free, largest free block, total auxiliary free, largest auxiliary block
            GL11C.glGetIntegerv(ATI_VBO_FREE_MEMORY, values);
            kib = values[0];
        }
        if (kib <= 0L || GL11C.glGetError() != GL11C.GL_NO_ERROR) {
            return -1L;
        }
        return kib * 1024L;
    }
}
