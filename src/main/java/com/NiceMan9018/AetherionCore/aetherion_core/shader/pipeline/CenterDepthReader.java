package com.NiceMan9018.AetherionCore.aetherion_core.shader.pipeline;

import com.mojang.blaze3d.platform.GlStateManager;
import org.lwjgl.opengl.GL11C;
import org.lwjgl.opengl.GL13C;
import org.lwjgl.opengl.GL15C;
import org.lwjgl.opengl.GL20C;
import org.lwjgl.opengl.GL21C;
import org.lwjgl.opengl.GL30C;
import org.lwjgl.opengl.GL32C;
import org.lwjgl.system.MemoryStack;

/**
 * Reads the depth-buffer value at the screen centre for {@code centerDepthSmooth} without stalling.
 * Phase 7.2: reading the depth buffer itself made the driver wait for the GPU inside
 * {@code glReadPixels} (13-19 % of the render thread under Complementary, whatever the read format),
 * so a one-pixel pass copies the centre depth into a 1x1 R32F colour texture and that is read into
 * one of {@value #RING} pixel-pack buffers, with a fence after it. The newest read whose fence has
 * passed is used; nothing waits. Render thread only.
 */
final class CenterDepthReader implements AutoCloseable {
    private static final int RING = 4;

    private final int[] buffers = new int[RING];
    private final long[] fences = new long[RING];
    private static final String VERTEX = """
            #version 330 core
            layout(location = 0) in vec3 vaPosition;
            void main() { gl_Position = vec4(vaPosition.xy * 2.0 - 1.0, 0.0, 1.0); }
            """;
    private static final String FRAGMENT = """
            #version 330 core
            uniform sampler2D u_Depth;
            uniform ivec2 u_Center;
            layout(location = 0) out float depth;
            void main() { depth = texelFetch(u_Depth, u_Center, 0).r; }
            """;

    private int next;
    private float last = Float.NaN;
    private final int program;
    private final int centerLocation;
    private final int texture;
    private final int framebuffer;

    CenterDepthReader() {
        int vertex = compile(GL20C.GL_VERTEX_SHADER, VERTEX);
        int fragment = compile(GL20C.GL_FRAGMENT_SHADER, FRAGMENT);
        program = GL20C.glCreateProgram();
        GL20C.glAttachShader(program, vertex);
        GL20C.glAttachShader(program, fragment);
        GL20C.glLinkProgram(program);
        GL20C.glDeleteShader(vertex);
        GL20C.glDeleteShader(fragment);
        if (GL20C.glGetProgrami(program, GL20C.GL_LINK_STATUS) == 0) {
            throw new IllegalStateException("Centre depth program failed to link: " + GL20C.glGetProgramInfoLog(program));
        }
        centerLocation = GL20C.glGetUniformLocation(program, "u_Center");
        GlStateManager._glUseProgram(program);
        GL20C.glUniform1i(GL20C.glGetUniformLocation(program, "u_Depth"), 0);
        GlStateManager._glUseProgram(0);
        texture = GL11C.glGenTextures();
        GlStateManager._bindTexture(texture);
        GL11C.glTexParameteri(GL11C.GL_TEXTURE_2D, GL11C.GL_TEXTURE_MIN_FILTER, GL11C.GL_NEAREST);
        GL11C.glTexParameteri(GL11C.GL_TEXTURE_2D, GL11C.GL_TEXTURE_MAG_FILTER, GL11C.GL_NEAREST);
        try (com.NiceMan9018.AetherionCore.aetherion_core.shader.target.PixelUnpack ignored =
                     com.NiceMan9018.AetherionCore.aetherion_core.shader.target.PixelUnpack.tight()) {
            GL11C.glTexImage2D(GL11C.GL_TEXTURE_2D, 0, GL30C.GL_R32F, 1, 1, 0, GL11C.GL_RED, GL11C.GL_FLOAT, 0L);
        }
        GlStateManager._bindTexture(0);
        framebuffer = GL30C.glGenFramebuffers();
        GlStateManager._glBindFramebuffer(GL30C.GL_FRAMEBUFFER, framebuffer);
        GL30C.glFramebufferTexture2D(GL30C.GL_FRAMEBUFFER, GL30C.GL_COLOR_ATTACHMENT0, GL11C.GL_TEXTURE_2D, texture, 0);
        GlStateManager._glBindFramebuffer(GL30C.GL_FRAMEBUFFER, 0);
        for (int i = 0; i < RING; i++) {
            buffers[i] = GL15C.glGenBuffers();
            GL15C.glBindBuffer(GL21C.GL_PIXEL_PACK_BUFFER, buffers[i]);
            GL15C.glBufferData(GL21C.GL_PIXEL_PACK_BUFFER, 4, GL15C.GL_STREAM_READ);
        }
        GL15C.glBindBuffer(GL21C.GL_PIXEL_PACK_BUFFER, 0);
    }

    /**
     * Queues a read of the depth texture's value at the centre of a {@code width} x {@code height}
     * image. Leaves its own framebuffer bound, the viewport at 1x1 and texture unit 0 empty; the
     * caller's next pass sets its own.
     */
    void request(FullscreenQuad quad, int depthTexture, int width, int height) {
        collect();
        if (fences[next] != 0L) {
            return; // all buffers still in flight: skip this frame's read
        }
        GlStateManager._glBindFramebuffer(GL30C.GL_FRAMEBUFFER, framebuffer);
        GL11C.glViewport(0, 0, 1, 1);
        GlStateManager._glUseProgram(program);
        GL20C.glUniform2i(centerLocation, width / 2, height / 2);
        GlStateManager._activeTexture(GL13C.GL_TEXTURE0);
        GlStateManager._bindTexture(depthTexture);
        GlStateManager._disableBlend();
        GlStateManager._disableDepthTest();
        quad.draw();
        GlStateManager._bindTexture(0);
        GL15C.glBindBuffer(GL21C.GL_PIXEL_PACK_BUFFER, buffers[next]);
        GlStateManager._glBindFramebuffer(GL30C.GL_READ_FRAMEBUFFER, framebuffer);
        GL11C.glReadPixels(0, 0, 1, 1, GL11C.GL_RED, GL11C.GL_FLOAT, 0L);
        GL15C.glBindBuffer(GL21C.GL_PIXEL_PACK_BUFFER, 0);
        fences[next] = GL32C.glFenceSync(GL32C.GL_SYNC_GPU_COMMANDS_COMPLETE, 0);
        next = (next + 1) % RING;
    }

    private static int compile(int type, String source) {
        int shader = GL20C.glCreateShader(type);
        GL20C.glShaderSource(shader, source);
        GL20C.glCompileShader(shader);
        if (GL20C.glGetShaderi(shader, GL20C.GL_COMPILE_STATUS) == 0) {
            String log = GL20C.glGetShaderInfoLog(shader);
            GL20C.glDeleteShader(shader);
            throw new IllegalStateException("Centre depth shader failed: " + log);
        }
        return shader;
    }

    /** Reads every finished buffer, oldest first, so {@link #last} is the newest finished value. */
    private void collect() {
        for (int k = 0; k < RING; k++) {
            int i = (next + k) % RING;
            if (fences[i] == 0L) {
                continue;
            }
            int status = GL32C.glClientWaitSync(fences[i], 0, 0L);
            if (status != GL32C.GL_ALREADY_SIGNALED && status != GL32C.GL_CONDITION_SATISFIED) {
                break; // later ones are not done either
            }
            GL32C.glDeleteSync(fences[i]);
            fences[i] = 0L;
            try (MemoryStack stack = MemoryStack.stackPush()) {
                var out = stack.malloc(4).order(java.nio.ByteOrder.nativeOrder());
                GL15C.glBindBuffer(GL21C.GL_PIXEL_PACK_BUFFER, buffers[i]);
                GL15C.glGetBufferSubData(GL21C.GL_PIXEL_PACK_BUFFER, 0L, out);
                GL15C.glBindBuffer(GL21C.GL_PIXEL_PACK_BUFFER, 0);
                last = out.getFloat(0);
            }
        }
    }

    /** The newest finished value, or {@code fallback} before there is one. */
    float latest(float fallback) {
        collect();
        return Float.isNaN(last) ? fallback : last;
    }

    @Override
    public void close() {
        for (long fence : fences) {
            if (fence != 0L) {
                GL32C.glDeleteSync(fence);
            }
        }
        GL15C.glDeleteBuffers(buffers);
        GL20C.glDeleteProgram(program);
        GlStateManager._deleteTexture(texture);
        FramebufferBinding.delete(framebuffer);
    }
}
