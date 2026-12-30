package com.NiceMan9018.AetherionCore.aetherion_core.core;

import com.NiceMan9018.AetherionCore.aetherion_core.AetherionConfig;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL11C;
import org.lwjgl.opengl.GLCapabilities;

/**
 * Picks the GPU backend tier from the live OpenGL context (render thread only).
 * <ul>
 *   <li>{@link Tier#MODERN} (A): OpenGL 4.5 whose mapped buffers work ({@link MappedMemory}). Persistent mapped upload ring + glMultiDrawElementsIndirect.</li>
 *   <li>{@link Tier#COMPAT} (B): OpenGL 3.3, including macOS. glBufferSubData + glMultiDrawElementsBaseVertex.</li>
 *   <li>{@link Tier#NONE}: below 3.3. Aetherion's terrain renderer stays off and vanilla draws terrain.</li>
 * </ul>
 */
public final class GlCapabilities {
    public enum Tier { MODERN, COMPAT, NONE }

    private GlCapabilities() {
    }

    public static Tier detect() {
        GLCapabilities caps = GL.getCapabilities();
        if (caps.OpenGL45 && !AetherionConfig.forceCompatBackend && MappedMemory.works()) {
            return Tier.MODERN;
        }
        if (caps.OpenGL33) {
            return Tier.COMPAT;
        }
        return Tier.NONE;
    }

    public static String describe() {
        return GL11C.glGetString(GL11C.GL_VERSION) + " / " + GL11C.glGetString(GL11C.GL_RENDERER);
    }
}
