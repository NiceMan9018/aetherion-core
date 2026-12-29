package com.NiceMan9018.AetherionCore.aetherion_core.core;

import com.mojang.blaze3d.systems.RenderSystem;

/** Thread-confinement checks. Every ClientLevel and every world context is render-thread-only. */
public final class RenderThread {
    private RenderThread() {
    }

    public static void check() {
        if (!RenderSystem.isOnRenderThread()) {
            throw new IllegalStateException("Must be called on the render thread, was " + Thread.currentThread().getName());
        }
    }
}
