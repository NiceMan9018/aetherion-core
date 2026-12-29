package com.NiceMan9018.AetherionCore.aetherion_core.shader.target;

import org.lwjgl.opengl.GL11C;
import org.lwjgl.opengl.GL12C;
import org.lwjgl.opengl.GL15C;
import org.lwjgl.opengl.GL21C;

/**
 * Pixel-unpack state for uploading tightly packed data from client memory. Vanilla's texture uploads
 * ({@code NativeImage._upload}) set {@code GL_UNPACK_ROW_LENGTH}, {@code SKIP_ROWS} and
 * {@code SKIP_PIXELS} for their own image and leave them set: an upload made after them with only
 * the alignment set reads rows of the wrong length from the wrong place, past the end of the buffer.
 * The driver then crashes the game (the user's crash on joining a world with a pack selected, 2026-12-17).
 * Saves the state, sets tight defaults with no unpack buffer bound, and restores it on close.
 */
public final class PixelUnpack implements AutoCloseable {
    private static final int[] PARAMETERS = {GL11C.GL_UNPACK_ALIGNMENT, GL11C.GL_UNPACK_ROW_LENGTH, GL11C.GL_UNPACK_SKIP_ROWS,
            GL11C.GL_UNPACK_SKIP_PIXELS, GL12C.GL_UNPACK_IMAGE_HEIGHT, GL12C.GL_UNPACK_SKIP_IMAGES};
    private static final int[] TIGHT = {1, 0, 0, 0, 0, 0};

    private final int[] saved = new int[PARAMETERS.length];
    private final int savedBuffer;

    private PixelUnpack() {
        for (int i = 0; i < PARAMETERS.length; i++) {
            saved[i] = GL11C.glGetInteger(PARAMETERS[i]);
            GL11C.glPixelStorei(PARAMETERS[i], TIGHT[i]);
        }
        savedBuffer = GL11C.glGetInteger(GL21C.GL_PIXEL_UNPACK_BUFFER_BINDING);
        if (savedBuffer != 0) {
            GL15C.glBindBuffer(GL21C.GL_PIXEL_UNPACK_BUFFER, 0);
        }
    }

    /** Tight unpacking until {@link #close()}: {@code try (PixelUnpack ignored = PixelUnpack.tight()) { upload }}. */
    public static PixelUnpack tight() {
        return new PixelUnpack();
    }

    @Override
    public void close() {
        for (int i = 0; i < PARAMETERS.length; i++) {
            GL11C.glPixelStorei(PARAMETERS[i], saved[i]);
        }
        if (savedBuffer != 0) {
            GL15C.glBindBuffer(GL21C.GL_PIXEL_UNPACK_BUFFER, savedBuffer);
        }
    }
}
