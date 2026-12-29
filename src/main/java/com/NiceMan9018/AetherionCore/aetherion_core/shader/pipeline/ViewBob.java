package com.NiceMan9018.AetherionCore.aetherion_core.shader.pipeline;

import org.joml.Matrix4f;

/**
 * This frame's view bobbing and hurt tilt, when {@code GameRendererMixin} moved them from the
 * projection into the camera matrix because a shader pack is selected. Render thread.
 */
public final class ViewBob {
    /** Whether this frame's bob is in the camera matrix (and not in the projection). */
    public static boolean moved;
    /** The bob matrix itself, when {@link #moved}. */
    public static final Matrix4f bob = new Matrix4f();

    private ViewBob() {
    }
}
