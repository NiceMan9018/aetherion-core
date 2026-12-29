package com.NiceMan9018.AetherionCore.aetherion_core.gpu.draw;

import com.NiceMan9018.AetherionCore.aetherion_core.Aetherion_core;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import org.lwjgl.opengl.GL20C;

/** One linked terrain shader variant (alpha test or not) and its uniform locations. */
public final class TerrainProgram implements AutoCloseable {
    private static final String ROOT = "/assets/" + Aetherion_core.MODID + "/shaders/terrain/";

    public final int id;
    public final int modelView;
    public final int projection;
    public final int regionOffset;
    public final int fogShape;
    public final int fogStart;
    public final int fogEnd;
    public final int fogColor;
    public final int colorModulator;
    public final int blockTex;
    public final int lightTex;
    public final int clipPlane;
    public final int separateAo;

    public TerrainProgram(float alphaCutoff) {
        String defines = alphaCutoff > 0.0F
                ? String.format(Locale.ROOT, "#define ALPHA_CUTOFF %.3f\n", alphaCutoff)
                : "";
        int vertex = compile(GL20C.GL_VERTEX_SHADER, source("terrain.vsh", ""));
        int fragment = compile(GL20C.GL_FRAGMENT_SHADER, source("terrain.fsh", defines));
        id = GL20C.glCreateProgram();
        GL20C.glAttachShader(id, vertex);
        GL20C.glAttachShader(id, fragment);
        GL20C.glLinkProgram(id);
        GL20C.glDetachShader(id, vertex);
        GL20C.glDetachShader(id, fragment);
        GL20C.glDeleteShader(vertex);
        GL20C.glDeleteShader(fragment);
        if (GL20C.glGetProgrami(id, GL20C.GL_LINK_STATUS) == 0) {
            String log = GL20C.glGetProgramInfoLog(id);
            GL20C.glDeleteProgram(id);
            throw new IllegalStateException("Terrain shader failed to link: " + log);
        }
        modelView = location("u_ModelView");
        projection = location("u_Projection");
        regionOffset = location("u_RegionOffset");
        fogShape = location("u_FogShape");
        fogStart = location("u_FogStart");
        fogEnd = location("u_FogEnd");
        fogColor = location("u_FogColor");
        colorModulator = location("u_ColorModulator");
        blockTex = location("u_BlockTex");
        lightTex = location("u_LightTex");
        clipPlane = location("u_ClipPlane");
        separateAo = location("u_SeparateAo");
    }

    private int location(String name) {
        return GL20C.glGetUniformLocation(id, name);
    }

    private static int compile(int type, String source) {
        int shader = GL20C.glCreateShader(type);
        GL20C.glShaderSource(shader, source);
        GL20C.glCompileShader(shader);
        if (GL20C.glGetShaderi(shader, GL20C.GL_COMPILE_STATUS) == 0) {
            String log = GL20C.glGetShaderInfoLog(shader);
            GL20C.glDeleteShader(shader);
            throw new IllegalStateException("Terrain shader failed to compile: " + log);
        }
        return shader;
    }

    /** Reads a shader from the mod jar and inserts {@code defines} after the #version line. */
    private static String source(String name, String defines) {
        try (InputStream in = TerrainProgram.class.getResourceAsStream(ROOT + name)) {
            if (in == null) {
                throw new IllegalStateException("Missing shader " + ROOT + name);
            }
            String text = new String(in.readAllBytes(), StandardCharsets.UTF_8);
            int lineEnd = text.indexOf('\n');
            return text.substring(0, lineEnd + 1) + defines + text.substring(lineEnd + 1);
        } catch (IOException e) {
            throw new IllegalStateException("Could not read shader " + name, e);
        }
    }

    @Override
    public void close() {
        GL20C.glDeleteProgram(id);
    }
}
