package com.NiceMan9018.AetherionCore.aetherion_core.shader.pipeline;

import com.mojang.blaze3d.platform.GlStateManager;
import org.lwjgl.opengl.GL20C;

/**
 * Writes clear values into G-buffer targets on the pixels the caller's stencil test lets through
 * (Phase 4b.6b): where a portal world shows only its sky, the pack's deferred and composite passes
 * then find "nothing drawn here" instead of the player's world's normals and material data behind
 * the portal. {@code glClear} ignores the stencil test, so this draws a quad.
 */
final class PortalGbufferClear implements AutoCloseable {
    static final int MAX_TARGETS = 8;
    private static final String VERTEX = """
            #version 330 core
            layout(location = 0) in vec3 vaPosition;
            void main() { gl_Position = vec4(vaPosition.xy * 2.0 - 1.0, 0.0, 1.0); }
            """;
    private static final String FRAGMENT;

    static {
        StringBuilder f = new StringBuilder("#version 330 core\nuniform vec4 u_Clear[" + MAX_TARGETS + "];\n");
        for (int i = 0; i < MAX_TARGETS; i++) {
            f.append("layout(location = ").append(i).append(") out vec4 out").append(i).append(";\n");
        }
        f.append("void main() {\n");
        for (int i = 0; i < MAX_TARGETS; i++) {
            f.append("    out").append(i).append(" = u_Clear[").append(i).append("];\n");
        }
        FRAGMENT = f.append("}\n").toString();
    }

    private final int program;
    private final int clear;

    PortalGbufferClear() {
        program = GL20C.glCreateProgram();
        int vertex = compile(GL20C.GL_VERTEX_SHADER, VERTEX);
        int fragment = compile(GL20C.GL_FRAGMENT_SHADER, FRAGMENT);
        GL20C.glAttachShader(program, vertex);
        GL20C.glAttachShader(program, fragment);
        GL20C.glLinkProgram(program);
        GL20C.glDeleteShader(vertex);
        GL20C.glDeleteShader(fragment);
        if (GL20C.glGetProgrami(program, GL20C.GL_LINK_STATUS) == 0) {
            throw new IllegalStateException("Portal G-buffer clear failed to link: " + GL20C.glGetProgramInfoLog(program));
        }
        clear = GL20C.glGetUniformLocation(program, "u_Clear");
    }

    /** Draws with the bound framebuffer's draw buffers; {@code colors} holds 4 floats per slot. */
    void draw(FullscreenQuad quad, float[] colors) {
        GlStateManager._glUseProgram(program);
        GL20C.glUniform4fv(clear, colors);
        quad.draw();
    }

    private static int compile(int type, String source) {
        int shader = GL20C.glCreateShader(type);
        GL20C.glShaderSource(shader, source);
        GL20C.glCompileShader(shader);
        if (GL20C.glGetShaderi(shader, GL20C.GL_COMPILE_STATUS) == 0) {
            String log = GL20C.glGetShaderInfoLog(shader);
            GL20C.glDeleteShader(shader);
            throw new IllegalStateException("Portal G-buffer clear shader failed: " + log);
        }
        return shader;
    }

    @Override
    public void close() {
        GL20C.glDeleteProgram(program);
    }
}
