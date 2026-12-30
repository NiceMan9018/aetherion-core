package com.NiceMan9018.AetherionCore.aetherion_core.core;

import com.mojang.logging.LogUtils;
import org.lwjgl.opengl.GL11C;
import org.lwjgl.opengl.GL15C;
import org.lwjgl.opengl.GL30C;
import org.lwjgl.opengl.GL44C;
import org.lwjgl.opengl.GL45C;
import org.lwjgl.system.MemoryUtil;
import org.slf4j.Logger;

/**
 * Whether the driver keeps what is written to a buffer mapped for good, which tier A's uploads rest on. Tried once with a
 * small buffer: AMD's Windows driver from 25.10.2 on is reported to break mapping when it takes the game for Minecraft
 * (2026-12-30), and a world without terrain is worse than tier B. Render thread only.
 */
public final class MappedMemory {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final int BYTES = 65536;
    private static final int FLAGS = GL30C.GL_MAP_WRITE_BIT | GL44C.GL_MAP_PERSISTENT_BIT | GL44C.GL_MAP_COHERENT_BIT;
    /** Tests: {@code -Daetherion.mappedMemory=fail} as if it did not work. */
    private static final boolean FAIL = System.getProperty("aetherion.mappedMemory", "").equals("fail");

    private static Boolean works;

    private MappedMemory() {
    }

    /** Only with an OpenGL 4.5 context. */
    public static boolean works() {
        if (works == null) {
            String problem = FAIL ? "test" : problem();
            works = problem == null;
            if (problem != null) {
                LOGGER.warn("The graphics driver's mapped buffers do not work ({}); Aetherion uses its OpenGL 3.3 mode", problem);
            }
        }
        return works;
    }

    private static String problem() {
        for (int i = 0; i < 64 && GL11C.glGetError() != GL11C.GL_NO_ERROR; i++) {
            // somebody else's
        }
        int from = GL45C.glCreateBuffers(), to = GL45C.glCreateBuffers();
        long back = MemoryUtil.nmemAllocChecked(BYTES);
        try {
            GL45C.glNamedBufferStorage(from, BYTES, FLAGS);
            GL45C.glNamedBufferStorage(to, BYTES, 0);
            long address = GL45C.nglMapNamedBufferRange(from, 0L, BYTES, FLAGS);
            int error = GL11C.glGetError();
            if (address == 0L || error != GL11C.GL_NO_ERROR) {
                return "error 0x" + Integer.toHexString(error);
            }
            for (int i = 0; i < BYTES; i += 4) {
                MemoryUtil.memPutInt(address + i, i * 0x9E3779B9 + 1);
            }
            GL45C.glCopyNamedBufferSubData(from, to, 0L, 0L, BYTES);
            GL45C.nglGetNamedBufferSubData(to, 0L, BYTES, back);
            error = GL11C.glGetError();
            if (error != GL11C.GL_NO_ERROR) {
                return "error 0x" + Integer.toHexString(error);
            }
            for (int i = 0; i < BYTES; i += 4) {
                if (MemoryUtil.memGetInt(back + i) != i * 0x9E3779B9 + 1) {
                    return "what was written did not arrive";
                }
            }
            return null;
        } finally {
            MemoryUtil.nmemFree(back);
            GL15C.glDeleteBuffers(from);
            GL15C.glDeleteBuffers(to);
        }
    }
}
