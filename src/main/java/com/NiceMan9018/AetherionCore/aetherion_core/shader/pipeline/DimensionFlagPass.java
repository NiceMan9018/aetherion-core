package com.NiceMan9018.AetherionCore.aetherion_core.shader.pipeline;

import com.mojang.blaze3d.platform.GlStateManager;
import org.lwjgl.opengl.GL11C;
import org.lwjgl.opengl.GL20C;
import org.lwjgl.opengl.GL30C;

/**
 * Writes the dimension flag from the portal stencil bits: for each portal drawn this frame, a
 * full-screen quad under "stencil == bit" writes the bit into the R8UI flag texture. The flag
 * texture and the main depth-stencil texture share one framebuffer, so no stencil texturing
 * (GL 4.3) is needed and the GL 3.3 backend works too.
 */
final class DimensionFlagPass implements AutoCloseable {
    private static final String VERTEX = """
            #version 330 core
            layout(location = 0) in vec3 vaPosition;
            void main() { gl_Position = vec4(vaPosition.xy * 2.0 - 1.0, 0.0, 1.0); }
            """;
    private static final String FRAGMENT = """
            #version 330 core
            uniform uint u_Value;
            layout(location = 0) out uint flag;
            void main() { flag = u_Value; }
            """;

    private final int program;
    private final int value;
    private final int framebuffer;

    DimensionFlagPass() {
        int vertex = compile(GL20C.GL_VERTEX_SHADER, VERTEX);
        int fragment = compile(GL20C.GL_FRAGMENT_SHADER, FRAGMENT);
        program = GL20C.glCreateProgram();
        GL20C.glAttachShader(program, vertex);
        GL20C.glAttachShader(program, fragment);
        GL20C.glLinkProgram(program);
        GL20C.glDeleteShader(vertex);
        GL20C.glDeleteShader(fragment);
        if (GL20C.glGetProgrami(program, GL20C.GL_LINK_STATUS) == 0) {
            throw new IllegalStateException("Dimension flag program failed to link: " + GL20C.glGetProgramInfoLog(program));
        }
        value = GL20C.glGetUniformLocation(program, "u_Value");
        framebuffer = GL30C.glGenFramebuffers();
    }

    /**
     * @param flagTexture  R8UI target (already cleared to 0 this frame)
     * @param depthStencil the main framebuffer's combined depth-stencil texture
     * @param portals      stencil bits 1..portals are in use this frame
     */
    void run(FullscreenQuad quad, int flagTexture, int depthStencil, int width, int height, int portals) {
        GlStateManager._glBindFramebuffer(GL30C.GL_FRAMEBUFFER, framebuffer);
        GL30C.glFramebufferTexture2D(GL30C.GL_FRAMEBUFFER, GL30C.GL_COLOR_ATTACHMENT0, GL11C.GL_TEXTURE_2D, flagTexture, 0);
        GL30C.glFramebufferTexture2D(GL30C.GL_FRAMEBUFFER, GL30C.GL_DEPTH_STENCIL_ATTACHMENT, GL11C.GL_TEXTURE_2D,
                depthStencil, 0);
        GL11C.glViewport(0, 0, width, height);
        GlStateManager._glUseProgram(program);
        GL11C.glEnable(GL11C.GL_STENCIL_TEST);
        GlStateManager._stencilMask(0x00);
        GlStateManager._stencilOp(GL11C.GL_KEEP, GL11C.GL_KEEP, GL11C.GL_KEEP);
        for (int bit = 1; bit <= portals; bit++) {
            GlStateManager._stencilFunc(GL11C.GL_EQUAL, bit, 0xFF);
            GL30C.glUniform1ui(value, bit);
            quad.draw();
        }
        GlStateManager._stencilFunc(GL11C.GL_ALWAYS, 0, 0xFF);
        GlStateManager._stencilMask(0xFF);
        GL11C.glDisable(GL11C.GL_STENCIL_TEST);
        GL30C.glFramebufferTexture2D(GL30C.GL_FRAMEBUFFER, GL30C.GL_DEPTH_STENCIL_ATTACHMENT, GL11C.GL_TEXTURE_2D, 0, 0);
        GL30C.glFramebufferTexture2D(GL30C.GL_FRAMEBUFFER, GL30C.GL_COLOR_ATTACHMENT0, GL11C.GL_TEXTURE_2D, 0, 0);
    }

    private static int compile(int type, String source) {
        int shader = GL20C.glCreateShader(type);
        GL20C.glShaderSource(shader, source);
        GL20C.glCompileShader(shader);
        if (GL20C.glGetShaderi(shader, GL20C.GL_COMPILE_STATUS) == 0) {
            String log = GL20C.glGetShaderInfoLog(shader);
            GL20C.glDeleteShader(shader);
            throw new IllegalStateException("Dimension flag shader failed: " + log);
        }
        return shader;
    }

    @Override
    public void close() {
        GL20C.glDeleteProgram(program);
        FramebufferBinding.delete(framebuffer);
    }
}
