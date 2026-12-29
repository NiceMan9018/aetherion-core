package com.NiceMan9018.AetherionCore.aetherion_core.shader.pipeline;

import com.NiceMan9018.AetherionCore.aetherion_core.shader.glsl.GlslPatcher;
import com.NiceMan9018.AetherionCore.aetherion_core.shader.pack.ProgramSource;
import com.NiceMan9018.AetherionCore.aetherion_core.shader.pack.SourceAssembler;
import com.NiceMan9018.AetherionCore.aetherion_core.shader.target.PackTargets;
import com.NiceMan9018.AetherionCore.aetherion_core.shader.target.ShadowTargets;
import com.NiceMan9018.AetherionCore.aetherion_core.shader.target.TargetSettings;
import com.NiceMan9018.AetherionCore.aetherion_core.shader.uniform.BuiltinUniforms;
import com.NiceMan9018.AetherionCore.aetherion_core.shader.uniform.CustomUniforms;
import com.NiceMan9018.AetherionCore.aetherion_core.shader.uniform.UniformValues;
import javax.annotation.Nullable;
import com.mojang.blaze3d.platform.GlStateManager;
import java.nio.FloatBuffer;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.joml.Matrix3f;
import org.joml.Matrix4f;
import org.lwjgl.opengl.GL11C;
import org.lwjgl.opengl.GL13C;
import org.lwjgl.opengl.GL20C;
import org.lwjgl.opengl.GL30C;
import org.lwjgl.opengl.GL32C;
import org.lwjgl.system.MemoryStack;

/**
 * One linked pack program for a full-screen pass. Samplers are given texture units in the order
 * they are found, and only those the program uses; the units then stay fixed for the program.
 * Uniforms (4b.4): every active non-sampler uniform is matched by name to one of the pack's custom
 * uniforms or a built-in ({@link BuiltinUniforms}) once, at link time, and set on every bind.
 * <p>
 * Full-screen geometry is a unit quad: {@code vaPosition} (0..1, z = 0) and {@code vaUV0}, with
 * {@code projectionMatrix} = ortho(0..1) and {@code modelViewMatrix} = identity.
 */
final class PackProgram implements AutoCloseable {
    static final int ATTRIBUTE_POSITION = 0;
    static final int ATTRIBUTE_UV = 1;
    /** Generic (non-array) attributes on the full-screen quad: white, +Z, no lightmap. */
    static final int ATTRIBUTE_COLOR = 2;
    static final int ATTRIBUTE_NORMAL = 3;
    static final int ATTRIBUTE_UV1 = 4;
    static final int ATTRIBUTE_UV2 = 5;
    private static final Pattern ERROR_LINE = Pattern.compile("^(?:ERROR: )?(\\d+)[:(](\\d+)\\)?");
    private static final Matrix4f ORTHO = new Matrix4f().setOrtho(0, 1, 0, 1, -1, 1);
    private static final Matrix4f IDENTITY = new Matrix4f();

    final String name;
    final int id;
    /** Colour targets this pass draws into, in output-location order. */
    final int[] drawTargets;
    /**
     * 9.2: colour targets whose mipmaps are generated right before this pass: those its own source
     * declares ({@code const bool colortexNMipmapEnabled = true}), as OptiFine and Iris do. Other passes
     * sample the levels as they were last generated.
     */
    final int[] mipmapTargets;
    /** The fragment shader can leave pixels unwritten. */
    final boolean discards;
    /** Samplers and value uniforms (4b.4). */
    final ProgramBindings bindings;
    private final int projectionMatrix, modelViewMatrix;
    private final int legacyModelView, legacyProjection;

    /**
     * @param maxGlslVersion highest {@code #version} the driver takes; compatibility-profile sources
     *                       are patched to core (GlslPatcher)
     * @param defines        the pack environment's macros, written into every stage
     * @param custom         the pack's custom uniforms, or null (compile test)
     * @param textures       the pack's own images, or null (compile test)
     * @param stage          texture stage of the program: prepare, deferred or composite (also final)
     * @param written        colour targets earlier passes of the stage wrote (TargetSettings.writtenBefore)
     * @throws IllegalStateException with a readable message (file and line) when compiling fails
     */
    PackProgram(ProgramSource source, int[] defaultTargets, int maxGlslVersion, Map<String, String> defines,
                @Nullable CustomUniforms custom, @Nullable PackTextureSet textures, String stage,
                java.util.Set<Integer> written) {
        name = source.name();
        int[] declared = source.directives().renderTargets();
        drawTargets = declared != null ? declared : defaultTargets;
        mipmapTargets = declaredMipmaps(source);
        discards = source.fragment().text().contains("discard");
        ProgramWarmup.Key key = warmKey(source, defaultTargets, maxGlslVersion, defines);
        int ready = ProgramWarmup.take(key);
        id = ready != 0 ? ready : link(source, key);
        bindings = new ProgramBindings(id, custom, 0, false, textures, stage, written);
        GlStateManager._glUseProgram(id);
        projectionMatrix = location("projectionMatrix");
        modelViewMatrix = location("modelViewMatrix");
        legacyModelView = location("aetherion_ModelViewMatrix");
        legacyProjection = location("aetherion_ProjectionMatrix");
        // Fixed for a full-screen pass: set once.
        try (MemoryStack stack = MemoryStack.stackPush()) {
            FloatBuffer m = stack.mallocFloat(16);
            setMatrix(location("aetherion_ModelViewMatrixInverse"), IDENTITY, m);
            setMatrix(location("aetherion_ProjectionMatrixInverse"), new Matrix4f(ORTHO).invert(), m);
            for (int i = 0; i < 3; i++) {
                setMatrix(location("aetherion_TextureMatrix[" + i + "]"), IDENTITY, m);
            }
            setMatrix(location("textureMatrix"), IDENTITY, m);
            for (String normalName : new String[]{"aetherion_NormalMatrix", "normalMatrix"}) {
                int normal = location(normalName);
                if (normal >= 0) {
                    GL20C.glUniformMatrix3fv(normal, false, new Matrix3f().get(stack.mallocFloat(9)));
                }
            }
        }
        GlStateManager._glUseProgram(0);
    }

    private static final List<ProgramWarmup.Attribute> ATTRIBUTES = List.of(
            new ProgramWarmup.Attribute(ATTRIBUTE_POSITION, "vaPosition"),
            new ProgramWarmup.Attribute(ATTRIBUTE_UV, "vaUV0"),
            new ProgramWarmup.Attribute(ATTRIBUTE_POSITION, "aetherion_Vertex"),
            new ProgramWarmup.Attribute(ATTRIBUTE_UV, "aetherion_MultiTexCoord0"),
            new ProgramWarmup.Attribute(ATTRIBUTE_COLOR, "aetherion_Color"),
            new ProgramWarmup.Attribute(ATTRIBUTE_NORMAL, "aetherion_Normal"),
            new ProgramWarmup.Attribute(ATTRIBUTE_UV1, "aetherion_MultiTexCoord1"),
            new ProgramWarmup.Attribute(ATTRIBUTE_UV2, "aetherion_MultiTexCoord2"),
            new ProgramWarmup.Attribute(ATTRIBUTE_COLOR, "vaColor"),
            new ProgramWarmup.Attribute(ATTRIBUTE_NORMAL, "vaNormal"),
            new ProgramWarmup.Attribute(ATTRIBUTE_UV1, "vaUV1"),
            new ProgramWarmup.Attribute(ATTRIBUTE_UV2, "vaUV2"));

    /** The patched sources, for {@link ProgramWarmup}; any thread. */
    static ProgramWarmup.Key warmKey(ProgramSource source, int[] defaultTargets, int maxGlslVersion, Map<String, String> defines) {
        return ProgramWarmup.text(List.of("full screen", source), () -> {
            int[] declared = source.directives().renderTargets();
            GlslPatcher.Options options = new GlslPatcher.Options(maxGlslVersion,
                    (declared != null ? declared : defaultTargets).length, defines);
            List<ProgramWarmup.Stage> stages = new ArrayList<>(3);
            stages.add(new ProgramWarmup.Stage(GL20C.GL_VERTEX_SHADER,
                    GlslPatcher.patch(source.vertex().text(), GlslPatcher.Stage.VERTEX, options).source()));
            if (source.geometry() != null) {
                stages.add(new ProgramWarmup.Stage(GL32C.GL_GEOMETRY_SHADER,
                        GlslPatcher.patch(source.geometry().text(), GlslPatcher.Stage.GEOMETRY, options).source()));
            }
            stages.add(new ProgramWarmup.Stage(GL20C.GL_FRAGMENT_SHADER,
                    GlslPatcher.patch(source.fragment().text(), GlslPatcher.Stage.FRAGMENT, options).source()));
            return new ProgramWarmup.Key(List.copyOf(stages), ATTRIBUTES);
        });
    }

    private static int link(ProgramSource source, ProgramWarmup.Key key) {
        List<Integer> shaders = new ArrayList<>(3);
        try {
            for (ProgramWarmup.Stage stage : key.stages()) {
                shaders.add(switch (stage.type()) {
                    case GL20C.GL_VERTEX_SHADER -> compile(stage, source.vertex(), source.name() + ".vsh");
                    case GL32C.GL_GEOMETRY_SHADER -> compile(stage, source.geometry(), source.name() + ".gsh");
                    default -> compile(stage, source.fragment(), source.name() + ".fsh");
                });
            }
        } catch (IllegalStateException e) {
            shaders.forEach(GL20C::glDeleteShader);
            throw e;
        }
        int id = GL20C.glCreateProgram();
        for (int shader : shaders) {
            GL20C.glAttachShader(id, shader);
        }
        for (ProgramWarmup.Attribute attribute : ATTRIBUTES) {
            GL20C.glBindAttribLocation(id, attribute.location(), attribute.name());
        }
        GL20C.glLinkProgram(id);
        for (int shader : shaders) {
            GL20C.glDetachShader(id, shader);
            GL20C.glDeleteShader(shader);
        }
        if (GL20C.glGetProgrami(id, GL20C.GL_LINK_STATUS) == 0) {
            String log = GL20C.glGetProgramInfoLog(id);
            GL20C.glDeleteProgram(id);
            throw new IllegalStateException(source.name() + " failed to link: " + log.strip());
        }
        return id;
    }

    /** Uses the program, binds its samplers to the targets' read sides and sets the uniforms. */
    void bind(PackTargets targets, DefaultTextures defaults, @Nullable ShadowTargets shadow, UniformValues values,
              @Nullable CustomUniforms custom) {
        GlStateManager._glUseProgram(id);
        values.viewWidth = targets.width();
        values.viewHeight = targets.height();
        bindings.bind(targets, defaults, shadow, values, custom, 0, 0);
        try (MemoryStack stack = MemoryStack.stackPush()) {
            FloatBuffer m = stack.mallocFloat(16);
            setMatrix(projectionMatrix, ORTHO, m);
            setMatrix(modelViewMatrix, IDENTITY, m);
            setMatrix(legacyProjection, ORTHO, m);
            setMatrix(legacyModelView, IDENTITY, m);
        }
        GL20C.glVertexAttrib4f(ATTRIBUTE_COLOR, 1.0F, 1.0F, 1.0F, 1.0F);
        GL20C.glVertexAttrib4f(ATTRIBUTE_NORMAL, 0.0F, 0.0F, 1.0F, 0.0F);
        GL20C.glVertexAttrib4f(ATTRIBUTE_UV1, 0.0F, 0.0F, 0.0F, 1.0F);
        GL20C.glVertexAttrib4f(ATTRIBUTE_UV2, 0.0F, 0.0F, 0.0F, 1.0F);
    }

    /** True if the program samples a target (mipmapped targets must be regenerated first). */
    private static int[] declaredMipmaps(ProgramSource source) {
        java.util.TreeSet<Integer> targets = new java.util.TreeSet<>();
        source.directives().consts().forEach((constName, value) -> {
            if (constName.endsWith("MipmapEnabled")) {
                int index = com.NiceMan9018.AetherionCore.aetherion_core.shader.pack.ProgramDirectives.targetIndex(
                        constName.substring(0, constName.length() - "MipmapEnabled".length()));
                if (index >= 0) {
                    if (value.value().equals("true")) {
                        targets.add(index);
                    } else {
                        targets.remove(index);
                    }
                }
            }
        });
        return targets.stream().mapToInt(Integer::intValue).toArray();
    }

    boolean samplesColor(int target) {
        return bindings.samplesColor(target);
    }

    private int location(String uniform) {
        return GL20C.glGetUniformLocation(id, uniform);
    }

    private static void setMatrix(int location, Matrix4f matrix, FloatBuffer scratch) {
        if (location >= 0) {
            GL20C.glUniformMatrix4fv(location, false, matrix.get(scratch));
        }
    }

    private static int compile(ProgramWarmup.Stage stage, SourceAssembler.Assembled source, String file) {
        int shader = GL20C.glCreateShader(stage.type());
        GL20C.glShaderSource(shader, stage.text());
        GL20C.glCompileShader(shader);
        if (GL20C.glGetShaderi(shader, GL20C.GL_COMPILE_STATUS) == 0) {
            String log = GL20C.glGetShaderInfoLog(shader);
            GL20C.glDeleteShader(shader);
            throw new IllegalStateException(file + " failed to compile:\n" + mapLog(log, source.files()));
        }
        return shader;
    }

    /**
     * Rewrites "0(12)" / "ERROR: 0:12" prefixes (source-string index, line) into "lib/x.glsl:12",
     * using the assembler's {@code #line} file table. Keeps the first 12 lines.
     */
    static String mapLog(String log, List<String> files) {
        StringBuilder out = new StringBuilder();
        int lines = 0;
        for (String line : log.strip().split("\n")) {
            if (lines++ == 12) {
                out.append("  ...\n");
                break;
            }
            Matcher m = ERROR_LINE.matcher(line.strip());
            if (m.find()) {
                int file = Integer.parseInt(m.group(1));
                String name = file == GlslPatcher.HEADER_SOURCE ? "<aetherion header>"
                        : file < files.size() ? files.get(file) : "source " + file;
                line = name + ":" + m.group(2) + line.strip().substring(m.end());
            }
            out.append("  ").append(line.strip()).append('\n');
        }
        return out.toString().stripTrailing();
    }

    @Override
    public void close() {
        GL20C.glDeleteProgram(id);
    }

    /** Draw buffers for a framebuffer with {@code count} colour attachments. */
    static int[] drawBuffers(int count) {
        int[] buffers = new int[count];
        for (int i = 0; i < count; i++) {
            buffers[i] = GL30C.GL_COLOR_ATTACHMENT0 + i;
        }
        return buffers;
    }

    static boolean isValidTarget(int target) {
        return target >= 0 && target < TargetSettings.MAX_COLOR_TARGETS;
    }
}
