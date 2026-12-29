package com.NiceMan9018.AetherionCore.aetherion_core.nativepack;

import com.NiceMan9018.AetherionCore.aetherion_core.shader.pipeline.ProgramWarmup;
import java.util.List;
import java.util.Map;
import org.lwjgl.opengl.GL11C;
import org.lwjgl.opengl.GL20C;
import org.lwjgl.opengl.GL31C;

/** Compiles and links; every message names the pack's own files. */
final class GlProgram {
    private GlProgram() {
    }

    /** @return the linked program */
    static int link(NativePipeline.Text text) {
        String name = text.name();
        int v = 0;
        int f = 0;
        try {
            v = compile(name, GL20C.GL_VERTEX_SHADER, text.vertex());
            f = compile(name, GL20C.GL_FRAGMENT_SHADER, text.fragment());
            int program = GL20C.glCreateProgram();
            GL20C.glAttachShader(program, v);
            GL20C.glAttachShader(program, f);
            GL20C.glLinkProgram(program);
            if (GL20C.glGetProgrami(program, GL20C.GL_LINK_STATUS) == GL11C.GL_FALSE) {
                String log = GL20C.glGetProgramInfoLog(program);
                GL20C.glDeleteProgram(program);
                throw new IllegalStateException(name + " does not link:\n" + shorten(log));
            }
            GL20C.glDetachShader(program, v);
            GL20C.glDetachShader(program, f);
            connect(program, text.units());
            return program;
        } finally {
            GL20C.glDeleteShader(v);
            GL20C.glDeleteShader(f);
        }
    }

    /** For {@link ProgramWarmup}, which compiles it without keeping the game waiting. What comes back has to be {@link #connect}ed. */
    static ProgramWarmup.Key key(NativePipeline.Text text) {
        return new ProgramWarmup.Key(List.of(new ProgramWarmup.Stage(GL20C.GL_VERTEX_SHADER, text.vertex().text()),
                new ProgramWarmup.Stage(GL20C.GL_FRAGMENT_SHADER, text.fragment().text())), List.of());
    }

    /** In OpenGL 3.3 a shader cannot say itself where its pictures and the frame's block are. */
    static void connect(int program, Map<String, Integer> units) {
        int block = GL31C.glGetUniformBlockIndex(program, FrameBlock.NAME);
        if (block != GL31C.GL_INVALID_INDEX) {
            GL31C.glUniformBlockBinding(program, block, FrameBlock.BINDING);
        }
        int before = GL11C.glGetInteger(GL20C.GL_CURRENT_PROGRAM);
        GL20C.glUseProgram(program);
        units.forEach((sampler, unit) -> GL20C.glUniform1i(GL20C.glGetUniformLocation(program, sampler), unit)); // -1, a sampler not used, is ignored
        GL20C.glUseProgram(before);
    }

    private static int compile(String name, int type, ShaderText.Assembled source) {
        int shader = GL20C.glCreateShader(type);
        GL20C.glShaderSource(shader, source.text());
        GL20C.glCompileShader(shader);
        if (GL20C.glGetShaderi(shader, GL20C.GL_COMPILE_STATUS) == GL11C.GL_FALSE) {
            String log = source.readable(GL20C.glGetShaderInfoLog(shader));
            GL20C.glDeleteShader(shader);
            throw new IllegalStateException(name + " does not compile:\n" + shorten(log));
        }
        return shader;
    }

    private static String shorten(String log) {
        List<String> lines = log.strip().lines().toList();
        return String.join("\n", lines.subList(0, Math.min(12, lines.size()))) + (lines.size() > 12 ? "\n..." : "");
    }
}
