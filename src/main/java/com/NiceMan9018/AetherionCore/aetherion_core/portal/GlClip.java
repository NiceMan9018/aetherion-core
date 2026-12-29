package com.NiceMan9018.AetherionCore.aetherion_core.portal;

import org.lwjgl.opengl.GL30C;

/** {@code GL_CLIP_DISTANCE0}, used by Aetherion's terrain shader for the portal exit plane. */
public final class GlClip {
    private GlClip() {
    }

    public static void enable() {
        GL30C.glEnable(GL30C.GL_CLIP_DISTANCE0);
    }

    public static void disable() {
        GL30C.glDisable(GL30C.GL_CLIP_DISTANCE0);
    }
}
