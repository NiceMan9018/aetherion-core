package com.NiceMan9018.AetherionCore.aetherion_core.portal;

import com.NiceMan9018.AetherionCore.aetherion_core.Aetherion_core;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.VertexBuffer;
import java.io.IOException;
import java.io.InputStream;
import java.nio.FloatBuffer;
import java.nio.charset.StandardCharsets;
import net.minecraft.client.renderer.ShaderInstance;
import org.joml.Matrix4f;
import org.lwjgl.opengl.GL11C;
import org.lwjgl.opengl.GL15C;
import org.lwjgl.opengl.GL20C;
import org.lwjgl.opengl.GL30C;
import org.lwjgl.system.MemoryStack;

/**
 * Draws quads for the stencil router: the portal surface (camera-relative, A's matrices) and the
 * full-screen sky fill of a secondary world (clip space, written at the far plane). One program,
 * one small buffer rewritten per draw. Render thread only.
 */
final class PortalProgram implements AutoCloseable {
    private static final String ROOT = "/assets/" + Aetherion_core.MODID + "/shaders/portal/";
    /** Of a surface: see {@link PortalOpening#outline}. */
    static final int MAX_CORNERS = 64;
    private static final Matrix4f IDENTITY = new Matrix4f();

    private final int program;
    private final int transform;
    private final int inverseViewProjection;
    private final int fogColor;
    private final int skyColor;
    private final int skyGradient;
    private final int minDepthLocation;
    /** See {@link #keepBehind}. */
    private float minDepth;
    private final int vertexArray;
    private final int vertexBuffer;

    PortalProgram() {
        int vertex = compile(GL20C.GL_VERTEX_SHADER, "portal.vsh");
        int fragment = compile(GL20C.GL_FRAGMENT_SHADER, "portal.fsh");
        program = GL20C.glCreateProgram();
        GL20C.glAttachShader(program, vertex);
        GL20C.glAttachShader(program, fragment);
        GL20C.glLinkProgram(program);
        GL20C.glDetachShader(program, vertex);
        GL20C.glDetachShader(program, fragment);
        GL20C.glDeleteShader(vertex);
        GL20C.glDeleteShader(fragment);
        if (GL20C.glGetProgrami(program, GL20C.GL_LINK_STATUS) == 0) {
            String log = GL20C.glGetProgramInfoLog(program);
            GL20C.glDeleteProgram(program);
            throw new IllegalStateException("Portal shader failed to link: " + log);
        }
        transform = GL20C.glGetUniformLocation(program, "u_Transform");
        inverseViewProjection = GL20C.glGetUniformLocation(program, "u_InverseViewProjection");
        fogColor = GL20C.glGetUniformLocation(program, "u_FogColor");
        skyColor = GL20C.glGetUniformLocation(program, "u_SkyColor");
        skyGradient = GL20C.glGetUniformLocation(program, "u_SkyGradient");
        minDepthLocation = GL20C.glGetUniformLocation(program, "u_MinDepth");

        vertexArray = GL30C.glGenVertexArrays();
        vertexBuffer = GL15C.glGenBuffers();
        GL30C.glBindVertexArray(vertexArray);
        GL15C.glBindBuffer(GL15C.GL_ARRAY_BUFFER, vertexBuffer);
        GL15C.glBufferData(GL15C.GL_ARRAY_BUFFER, (long) MAX_CORNERS * 3 * Float.BYTES, GL15C.GL_DYNAMIC_DRAW);
        GL20C.glEnableVertexAttribArray(0);
        GL20C.glVertexAttribPointer(0, 3, GL11C.GL_FLOAT, false, 3 * Float.BYTES, 0L);
        GL15C.glBindBuffer(GL15C.GL_ARRAY_BUFFER, 0);
        VertexBuffer.unbind();
    }

    /** Depths nearer than this are written as this, until set back to 0. */
    void keepBehind(float depth) {
        minDepth = depth;
    }

    /** Draws a convex surface given as corners in fan order, transformed by {@code mvp}. */
    void drawSurface(float[] corners, Matrix4f mvp) {
        bind(mvp, IDENTITY, null, null, false);
        draw(corners);
    }

    /** Full-screen quad at the far plane, coloured as the secondary world's sky and fog. */
    void drawSky(Matrix4f inverseViewProjection, float[] fog, float[] sky, boolean gradient) {
        bind(IDENTITY, inverseViewProjection, fog, sky, gradient);
        draw(FULL_SCREEN);
    }

    private static final float[] FULL_SCREEN = {
            -1.0F, -1.0F, 1.0F,
            1.0F, -1.0F, 1.0F,
            1.0F, 1.0F, 1.0F,
            -1.0F, 1.0F, 1.0F
    };

    private void bind(Matrix4f mvp, Matrix4f inverse, float[] fog, float[] sky, boolean gradient) {
        GL20C.glUseProgram(program);
        try (MemoryStack stack = MemoryStack.stackPush()) {
            FloatBuffer matrix = stack.mallocFloat(16);
            GL20C.glUniformMatrix4fv(transform, false, mvp.get(matrix));
            GL20C.glUniformMatrix4fv(inverseViewProjection, false, inverse.get(matrix));
        }
        if (fog != null) {
            GL20C.glUniform4f(fogColor, fog[0], fog[1], fog[2], 1.0F);
            GL20C.glUniform4f(skyColor, sky[0], sky[1], sky[2], 1.0F);
        }
        GL20C.glUniform1i(skyGradient, gradient ? 1 : 0);
        GL20C.glUniform1f(minDepthLocation, minDepth);
    }

    private void draw(float[] corners) {
        GL30C.glBindVertexArray(vertexArray);
        GL15C.glBindBuffer(GL15C.GL_ARRAY_BUFFER, vertexBuffer);
        GL15C.glBufferSubData(GL15C.GL_ARRAY_BUFFER, 0L, corners);
        GL15C.glBindBuffer(GL15C.GL_ARRAY_BUFFER, 0);
        GL11C.glDrawArrays(GL11C.GL_TRIANGLE_FAN, 0, corners.length / 3);
    }

    /** Hands GL back to vanilla: no VAO, program 0 and ShaderInstance's program cache reset. */
    static void restoreVanillaState() {
        VertexBuffer.unbind();
        ShaderInstance shader = RenderSystem.getShader();
        if (shader != null) {
            shader.clear();
        } else {
            GL20C.glUseProgram(0);
        }
    }

    private static int compile(int type, String name) {
        String source;
        try (InputStream in = PortalProgram.class.getResourceAsStream(ROOT + name)) {
            if (in == null) {
                throw new IllegalStateException("Missing shader " + ROOT + name);
            }
            source = new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new IllegalStateException("Could not read shader " + name, e);
        }
        int shader = GL20C.glCreateShader(type);
        GL20C.glShaderSource(shader, source);
        GL20C.glCompileShader(shader);
        if (GL20C.glGetShaderi(shader, GL20C.GL_COMPILE_STATUS) == 0) {
            String log = GL20C.glGetShaderInfoLog(shader);
            GL20C.glDeleteShader(shader);
            throw new IllegalStateException("Portal shader " + name + " failed to compile: " + log);
        }
        return shader;
    }

    @Override
    public void close() {
        GL20C.glDeleteProgram(program);
        GL15C.glDeleteBuffers(vertexBuffer);
        GL30C.glDeleteVertexArrays(vertexArray);
    }
}
