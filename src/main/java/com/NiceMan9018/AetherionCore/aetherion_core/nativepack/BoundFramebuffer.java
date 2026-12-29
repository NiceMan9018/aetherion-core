package com.NiceMan9018.AetherionCore.aetherion_core.nativepack;

import org.lwjgl.opengl.GL11C;
import org.lwjgl.opengl.GL30C;

/**
 * A framebuffer bound only to be changed, as OpenGL 3.3 wants it. Closing binds back what was there: framebuffers are
 * made in the middle of draws, and the game and {@code FramebufferBinding} keep track of the one in use.
 */
record BoundFramebuffer(int read, int draw) implements AutoCloseable {
    static BoundFramebuffer of(int framebuffer) {
        BoundFramebuffer before = new BoundFramebuffer(GL11C.glGetInteger(GL30C.GL_READ_FRAMEBUFFER_BINDING),
                GL11C.glGetInteger(GL30C.GL_DRAW_FRAMEBUFFER_BINDING));
        GL30C.glBindFramebuffer(GL30C.GL_FRAMEBUFFER, framebuffer);
        return before;
    }

    @Override
    public void close() {
        GL30C.glBindFramebuffer(GL30C.GL_READ_FRAMEBUFFER, read);
        GL30C.glBindFramebuffer(GL30C.GL_DRAW_FRAMEBUFFER, draw);
    }
}
