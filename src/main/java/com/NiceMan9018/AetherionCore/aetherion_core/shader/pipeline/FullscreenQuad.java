package com.NiceMan9018.AetherionCore.aetherion_core.shader.pipeline;

import org.lwjgl.opengl.GL11C;
import org.lwjgl.opengl.GL15C;
import org.lwjgl.opengl.GL20C;
import org.lwjgl.opengl.GL30C;

/** The unit quad full-screen passes draw: position (0..1, z = 0) at location 0, uv at location 1. */
final class FullscreenQuad implements AutoCloseable {
    private final int vertexArray;
    private final int buffer;

    FullscreenQuad() {
        float[] data = {
                0, 0, 0, 0, 0,
                1, 0, 0, 1, 0,
                1, 1, 0, 1, 1,
                0, 1, 0, 0, 1,
        };
        vertexArray = GL30C.glGenVertexArrays();
        buffer = GL15C.glGenBuffers();
        GL30C.glBindVertexArray(vertexArray);
        GL15C.glBindBuffer(GL15C.GL_ARRAY_BUFFER, buffer);
        GL15C.glBufferData(GL15C.GL_ARRAY_BUFFER, data, GL15C.GL_STATIC_DRAW);
        GL20C.glEnableVertexAttribArray(PackProgram.ATTRIBUTE_POSITION);
        GL20C.glVertexAttribPointer(PackProgram.ATTRIBUTE_POSITION, 3, GL11C.GL_FLOAT, false, 5 * Float.BYTES, 0L);
        GL20C.glEnableVertexAttribArray(PackProgram.ATTRIBUTE_UV);
        GL20C.glVertexAttribPointer(PackProgram.ATTRIBUTE_UV, 2, GL11C.GL_FLOAT, false, 5 * Float.BYTES, 3L * Float.BYTES);
        GL15C.glBindBuffer(GL15C.GL_ARRAY_BUFFER, 0);
        GL30C.glBindVertexArray(0);
    }

    void draw() {
        GL30C.glBindVertexArray(vertexArray);
        GL11C.glDrawArrays(GL11C.GL_TRIANGLE_FAN, 0, 4);
        GL30C.glBindVertexArray(0);
    }

    @Override
    public void close() {
        GL30C.glDeleteVertexArrays(vertexArray);
        GL15C.glDeleteBuffers(buffer);
    }
}
