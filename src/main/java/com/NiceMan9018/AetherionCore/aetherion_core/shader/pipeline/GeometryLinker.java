package com.NiceMan9018.AetherionCore.aetherion_core.shader.pipeline;

import com.NiceMan9018.AetherionCore.aetherion_core.shader.glsl.GlslPatcher;
import com.NiceMan9018.AetherionCore.aetherion_core.shader.pack.ProgramSource;
import java.util.Map;
import org.lwjgl.opengl.GL20C;

/** Patches and links a pack's geometry program as a plain GL program, without vanilla's ShaderInstance. Render thread. */
final class GeometryLinker {
    private GeometryLinker() {
    }

    /** The patched sources, for {@link ProgramWarmup}; any thread. */
    static ProgramWarmup.Key warmKey(ProgramSource source, int maxGlsl, Map<String, String> defines, GlslPatcher.Geometry geometry) {
        return ProgramWarmup.text(java.util.List.of("linker", source, geometry, maxGlsl), () -> {
            int[] declared = source.directives().renderTargets();
            GlslPatcher.Options options = new GlslPatcher.Options(maxGlsl, declared != null ? declared.length : 1, defines, geometry);
            String vertex = GlslPatcher.patch(source.vertex().text(), GlslPatcher.Stage.VERTEX, options).source();
            String fragment = GlslPatcher.patch(source.fragment().text(), GlslPatcher.Stage.FRAGMENT, options).source();
            if (geometry.dh() == null) {
                vertex = GlslPatcher.injectClipDistance(vertex);
            }
            return new ProgramWarmup.Key(java.util.List.of(new ProgramWarmup.Stage(GL20C.GL_VERTEX_SHADER, vertex),
                    new ProgramWarmup.Stage(GL20C.GL_FRAGMENT_SHADER, fragment)), java.util.List.of());
        });
    }

    /**
     * @return the linked program; the caller deletes it
     * @throws IllegalStateException with the pack's file and line when it does not compile or link
     */
    static int link(ProgramSource source, int maxGlsl, Map<String, String> defines, GlslPatcher.Geometry geometry) {
        String kind = geometry.dh() != null ? " (Distant Horizons)" : " (terrain)";
        if (source.geometry() != null) {
            throw new IllegalStateException("geometry shaders in geometry programs are not supported yet");
        }
        ProgramWarmup.Key key;
        try {
            key = warmKey(source, maxGlsl, defines, geometry);
        } catch (RuntimeException e) {
            throw new IllegalStateException("patch" + kind + ":\n" + e.getMessage(), e);
        }
        int ready = ProgramWarmup.take(key);
        if (ready != 0) {
            return ready;
        }
        int program = GL20C.glCreateProgram();
        int[] shaders = new int[2];
        boolean linked = false;
        try {
            String[] texts = {key.stages().get(0).text(), key.stages().get(1).text()};
            int[] types = {GL20C.GL_VERTEX_SHADER, GL20C.GL_FRAGMENT_SHADER};
            for (int i = 0; i < 2; i++) {
                shaders[i] = GL20C.glCreateShader(types[i]);
                GL20C.glShaderSource(shaders[i], texts[i]);
                GL20C.glCompileShader(shaders[i]);
                if (GL20C.glGetShaderi(shaders[i], GL20C.GL_COMPILE_STATUS) == 0) {
                    throw new IllegalStateException((i == 0 ? "vertex" : "fragment") + kind + ":\n"
                            + PackProgram.mapLog(GL20C.glGetShaderInfoLog(shaders[i]),
                            (i == 0 ? source.vertex() : source.fragment()).files()));
                }
                GL20C.glAttachShader(program, shaders[i]);
            }
            GL20C.glLinkProgram(program);
            if (GL20C.glGetProgrami(program, GL20C.GL_LINK_STATUS) == 0) {
                throw new IllegalStateException("link" + kind + ":\n" + GL20C.glGetProgramInfoLog(program));
            }
            linked = true;
            return program;
        } finally {
            for (int shader : shaders) {
                if (shader != 0) {
                    GL20C.glDeleteShader(shader);
                }
            }
            if (!linked) {
                GL20C.glDeleteProgram(program);
            }
        }
    }
}
