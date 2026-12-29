package com.NiceMan9018.AetherionCore.aetherion_core.shader.pipeline;

import com.NiceMan9018.AetherionCore.aetherion_core.shader.target.PackTargets;
import com.NiceMan9018.AetherionCore.aetherion_core.shader.target.PixelUnpack;
import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import java.nio.ByteBuffer;
import org.lwjgl.opengl.GL11C;
import org.lwjgl.opengl.GL12C;
import org.lwjgl.opengl.GL30C;
import org.lwjgl.system.MemoryStack;

/**
 * Depth of Distant Horizons' terrain (IP.6): {@link #all} is drawn into ({@code dhDepthTex},
 * {@code dhDepthTex0}), {@link #solid} is its copy from before the water ({@code dhDepthTex1}).
 * Render thread only.
 */
final class DhDepth implements AutoCloseable {
    final int all = GL11C.glGenTextures();
    final int solid = GL11C.glGenTextures();
    private final int allFramebuffer = GL30C.glGenFramebuffers();
    private final int solidFramebuffer = GL30C.glGenFramebuffers();
    int width;
    int height;

    /** Every frame, also when DH then draws nothing: as large as the targets, and "nothing drawn". */
    void beginFrame(PackTargets targets) {
        if (width != targets.width() || height != targets.height()) {
            width = targets.width();
            height = targets.height();
            allocate(all, allFramebuffer);
            allocate(solid, solidFramebuffer);
        }
        GlStateManager._glBindFramebuffer(GL30C.GL_FRAMEBUFFER, allFramebuffer);
        RenderSystem.depthMask(true);
        try (MemoryStack stack = MemoryStack.stackPush()) {
            GL30C.glClearBufferfv(GL11C.GL_DEPTH, 0, stack.floats(1.0F));
        }
        RenderSystem.depthMask(false);
        targets.dhDepthTexture = all;
        targets.dhSolidDepthTexture = all; // the same until the copy is made
    }

    /** After the solid world: the water is drawn after this. */
    void copySolid(PackTargets targets) {
        GlStateManager._glBindFramebuffer(GL30C.GL_READ_FRAMEBUFFER, allFramebuffer);
        GlStateManager._glBindFramebuffer(GL30C.GL_DRAW_FRAMEBUFFER, solidFramebuffer);
        GL30C.glBlitFramebuffer(0, 0, width, height, 0, 0, width, height, GL11C.GL_DEPTH_BUFFER_BIT, GL11C.GL_NEAREST);
        targets.dhSolidDepthTexture = solid;
    }

    private void allocate(int texture, int framebuffer) {
        GlStateManager._bindTexture(texture);
        try (PixelUnpack ignored = PixelUnpack.tight()) {
            GL11C.glTexImage2D(GL11C.GL_TEXTURE_2D, 0, GL30C.GL_DEPTH_COMPONENT32F, width, height, 0,
                    GL11C.GL_DEPTH_COMPONENT, GL11C.GL_FLOAT, (ByteBuffer) null);
        }
        GL11C.glTexParameteri(GL11C.GL_TEXTURE_2D, GL11C.GL_TEXTURE_MIN_FILTER, GL11C.GL_NEAREST);
        GL11C.glTexParameteri(GL11C.GL_TEXTURE_2D, GL11C.GL_TEXTURE_MAG_FILTER, GL11C.GL_NEAREST);
        GL11C.glTexParameteri(GL11C.GL_TEXTURE_2D, GL11C.GL_TEXTURE_WRAP_S, GL12C.GL_CLAMP_TO_EDGE);
        GL11C.glTexParameteri(GL11C.GL_TEXTURE_2D, GL11C.GL_TEXTURE_WRAP_T, GL12C.GL_CLAMP_TO_EDGE);
        GlStateManager._bindTexture(0);
        GlStateManager._glBindFramebuffer(GL30C.GL_FRAMEBUFFER, framebuffer);
        GL30C.glFramebufferTexture2D(GL30C.GL_FRAMEBUFFER, GL30C.GL_DEPTH_ATTACHMENT, GL11C.GL_TEXTURE_2D, texture, 0);
        GL11C.glDrawBuffer(GL11C.GL_NONE);
        GL11C.glReadBuffer(GL11C.GL_NONE);
    }

    @Override
    public void close() {
        FramebufferBinding.delete(allFramebuffer);
        FramebufferBinding.delete(solidFramebuffer);
        GlStateManager._deleteTexture(all);
        GlStateManager._deleteTexture(solid);
    }
}
