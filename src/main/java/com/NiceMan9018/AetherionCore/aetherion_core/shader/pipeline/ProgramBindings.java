package com.NiceMan9018.AetherionCore.aetherion_core.shader.pipeline;

import com.NiceMan9018.AetherionCore.aetherion_core.shader.pack.ProgramDirectives;
import com.NiceMan9018.AetherionCore.aetherion_core.shader.target.PackTargets;
import com.NiceMan9018.AetherionCore.aetherion_core.shader.uniform.BuiltinUniforms;
import com.NiceMan9018.AetherionCore.aetherion_core.shader.uniform.CustomUniforms;
import com.NiceMan9018.AetherionCore.aetherion_core.shader.uniform.UniformValues;
import com.NiceMan9018.AetherionCore.aetherion_core.shader.pbr.PbrTextures;
import com.mojang.blaze3d.platform.GlStateManager;
import java.nio.FloatBuffer;
import java.nio.IntBuffer;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import javax.annotation.Nullable;
import org.lwjgl.opengl.GL11C;
import org.lwjgl.opengl.GL13C;
import org.lwjgl.opengl.GL20C;
import org.lwjgl.opengl.GL30C;
import org.lwjgl.opengl.GL33C;
import org.lwjgl.opengl.GL42C;
import com.NiceMan9018.AetherionCore.aetherion_core.shader.target.ShadowTargets;
import org.lwjgl.system.MemoryStack;

/**
 * What a linked pack program reads, found once by enumerating its active uniforms (Phase 4b.4/4b.5):
 * samplers by their pack-format names, each given a texture unit, and value uniforms matched to a
 * custom uniform of the pack or a built-in. Shared by full-screen passes ({@link PackProgram}) and
 * geometry programs ({@code PackShaderInstance}). Render thread only.
 */
public final class ProgramBindings {
    /** Where a sampler's texture comes from. */
    public enum Source {
        COLOR, DEPTH, DH_DEPTH, NOISE, DIMENSION, SHADOW, SHADOW_FILTERED, SHADOW_COLOR, NORMALS, SPECULAR,
        /** Geometry passes: the draw's own texture (vanilla's Sampler0). */
        ALBEDO,
        /** Geometry passes: the lightmap (vanilla's Sampler2). */
        LIGHTMAP,
        /** An image the pack ships ({@code texture.<stage>.<name>}, {@code customTexture.<name>}, {@code texture.noise}). */
        CUSTOM,
        /** A custom image ({@code image.<name>}) read through its sampler; index into the pack's images. */
        IMAGE
    }

    /** What an image uniform writes to: a custom image, or the texture {@code colortexN}/{@code shadowcolorN} reads right now. */
    private enum ImageSource { PACK, COLOR, SHADOW_COLOR }

    /** An image uniform: image {@code index} of its source goes to image unit {@code unit}. */
    record ImageUnit(ImageSource source, int index, int unit) {
    }

    /** {@code colorimg4} and {@code shadowcolorimg0}; null for any other name. */
    @Nullable
    private static ImageUnit targetImage(String name, int unit) {
        boolean shadow = name.startsWith("shadowcolorimg");
        if (!shadow && !name.startsWith("colorimg")) {
            return null;
        }
        String number = name.substring(shadow ? "shadowcolorimg".length() : "colorimg".length());
        if (!number.matches("\\d{1,2}")) {
            return null;
        }
        int index = Integer.parseInt(number);
        int count = shadow ? com.NiceMan9018.AetherionCore.aetherion_core.shader.target.ShadowSettings.MAX_COLORS
                : com.NiceMan9018.AetherionCore.aetherion_core.shader.target.TargetSettings.MAX_COLOR_TARGETS;
        return index < count ? new ImageUnit(shadow ? ImageSource.SHADOW_COLOR : ImageSource.COLOR, index, unit) : null;
    }

    private static void bindTargetImage(int unit, int texture) {
        if (texture == 0) {
            GL42C.glBindImageTexture(unit, 0, 0, false, 0, GL42C.GL_READ_WRITE, GL42C.GL_R32UI);
            return;
        }
        int previous = GL11C.glGetInteger(GL11C.GL_TEXTURE_BINDING_2D);
        GL11C.glBindTexture(GL11C.GL_TEXTURE_2D, texture);
        int format = GL11C.glGetTexLevelParameteri(GL11C.GL_TEXTURE_2D, 0, GL11C.GL_TEXTURE_INTERNAL_FORMAT);
        GL11C.glBindTexture(GL11C.GL_TEXTURE_2D, previous);
        GL42C.glBindImageTexture(unit, texture, 0, false, 0, GL42C.GL_READ_WRITE, format);
    }

    public record Sampler(Source source, int index, int unit) {
    }

    private record Value(String name, int location, int glType, @Nullable BuiltinUniforms.Builtin builtin, double[] scratch) {
        /** {@code scratch}: the built-in's value, reused on every bind (one per value, so no allocation per draw). */
        Value(String name, int location, int glType, @Nullable BuiltinUniforms.Builtin builtin) {
            this(name, location, glType, builtin, new double[builtin != null ? builtin.size() : 0]);
        }

    }

    /** Uniforms the caller sets itself (fixed matrices, patcher names, vanilla's ChunkOffset). */
    private static final Set<String> CALLER_UNIFORMS = Set.of("projectionMatrix", "modelViewMatrix",
            "textureMatrix", "normalMatrix", "chunkOffset", "ChunkOffset", "aetherion_ModelViewMatrix",
            "aetherion_ProjectionMatrix", "aetherion_ModelViewMatrixInverse", "aetherion_ProjectionMatrixInverse",
            "aetherion_NormalMatrix", "aetherion_TextureMatrix", "aetherion_TextureMatrix0", "aetherion_dimensionValue",
            "aetherion_g_ModelView", "aetherion_g_Projection", "aetherion_g_ColorModulator", "aetherion_ClipPlane", "aetherion_minLight",
            "aetherion_dh_ModelOffset", "aetherion_dh_MicroOffset", "aetherion_dh_OffsetChunk", "aetherion_dh_OffsetSubChunk",
            "aetherion_dh_CameraChunk", "aetherion_dh_CameraSubChunk", "aetherion_dh_SkyLight", "aetherion_dh_BlockLight");

    final List<Sampler> samplers = new ArrayList<>();
    /** Custom images the program reads or writes with imageLoad/imageStore. */
    final List<ImageUnit> imageUnits = new ArrayList<>();
    private final List<Value> values = new ArrayList<>();
    /** Active uniforms nothing supplies (they stay 0); for the compile report. */
    final List<String> unsupplied = new ArrayList<>();
    private final int program;
    /** Whether the program reads a normal or specular map (IP.6). */
    private boolean samplesPbr;
    @Nullable
    private final PackTextureSet textures;

    /**
     * @param firstUnit first texture unit to hand out (geometry passes keep 0–2 for vanilla's)
     * @param geometry  whether the program draws geometry (albedo and lightmap samplers exist)
     * @param textures  the pack's own images, or null (compile test)
     * @param stage     the program's texture stage: prepare, gbuffers (also shadow), deferred or composite (also final)
     */
    ProgramBindings(int program, @Nullable CustomUniforms custom, int firstUnit, boolean geometry,
                    @Nullable PackTextureSet textures, String stage) {
        this(program, custom, firstUnit, geometry, textures, stage, java.util.Set.of());
    }

    /** {@code written}: targets earlier passes of the stage wrote, see {@code TargetSettings.writtenBefore}. */
    ProgramBindings(int program, @Nullable CustomUniforms custom, int firstUnit, boolean geometry,
                    @Nullable PackTextureSet textures, String stage, java.util.Set<Integer> written) {
        this.program = program;
        this.textures = textures;
        GlStateManager._glUseProgram(program);
        int unit = firstUnit;
        int count = GL20C.glGetProgrami(program, GL20C.GL_ACTIVE_UNIFORMS);
        // OptiFine: once a program declares watershadow, "shadow" is shadowtex1 (no translucents).
        boolean waterShadow = GL20C.glGetUniformLocation(program, "watershadow") >= 0;
        try (MemoryStack stack = MemoryStack.stackPush()) {
            IntBuffer size = stack.mallocInt(1);
            IntBuffer type = stack.mallocInt(1);
            for (int i = 0; i < count; i++) {
                String name = GL20C.glGetActiveUniform(program, i, size, type);
                int glType = type.get(0);
                if (name.endsWith("[0]")) {
                    name = name.substring(0, name.length() - 3);
                }
                if (name.startsWith("gl_")) {
                    continue;
                }
                int location = GL20C.glGetUniformLocation(program, name);
                if (location < 0) {
                    continue;
                }
                if (isImage(glType)) {
                    int image = textures != null ? textures.images.declared().indexOfImage(name) : -1;
                    ImageUnit unitOf = image >= 0 ? new ImageUnit(ImageSource.PACK, image, imageUnits.size())
                            : targetImage(name, imageUnits.size());
                    if (unitOf == null) {
                        unsupplied.add(name);
                        com.mojang.logging.LogUtils.getLogger().warn("A shader of the pack writes to image '{}', which is not there", name);
                    } else {
                        GL20C.glUniform1i(location, unitOf.unit);
                        imageUnits.add(unitOf);
                    }
                    continue;
                }
                if (isSampler(glType)) {
                    int image = textures != null ? textures.find(stage, name, written, dimensions(glType)) : -1;
                    if (image >= 0) {
                        textures.boundSamplers++;
                    }
                    int customImage = textures != null && image < 0 ? textures.images.declared().indexOfSampler(name) : -1;
                    Sampler sampler = image >= 0 ? new Sampler(Source.CUSTOM, image, unit)
                            : customImage >= 0 ? new Sampler(Source.IMAGE, customImage, unit)
                            : sampler(name, glType, geometry, unit, waterShadow);
                    if (sampler == null) {
                        unsupplied.add(name);
                    } else {
                        GL20C.glUniform1i(location, sampler.unit);
                        samplers.add(sampler);
                        samplesPbr |= sampler.source == Source.NORMALS || sampler.source == Source.SPECULAR;
                        unit++;
                    }
                    continue;
                }
                if (!isValueType(glType) || CALLER_UNIFORMS.contains(name)) {
                    continue;
                }
                if (BuiltinUniforms.isWorldArray(name)) {
                    // Phase 4b.6b: one value per element, each reading its world's values.
                    for (int index = 0; index < UniformValues.MAX_WORLDS; index++) {
                        int element = GL20C.glGetUniformLocation(program, name + "[" + index + "]");
                        if (element >= 0) {
                            values.add(new Value(name + "[" + index + "]", element, glType,
                                    BuiltinUniforms.worldElement(name, index)));
                        }
                    }
                    continue;
                }
                if (custom != null && custom.uniform(name) != null) {
                    values.add(new Value(name, location, glType, null));
                    continue;
                }
                BuiltinUniforms.Builtin builtin = BuiltinUniforms.get(name);
                if (builtin != null) {
                    values.add(new Value(name, location, glType, builtin));
                } else {
                    unsupplied.add(name);
                }
            }
        }
        GlStateManager._glUseProgram(0);
    }

    @Nullable
    private static Sampler sampler(String name, int glType, boolean geometry, int unit, boolean waterShadow) {
        boolean shadowType = glType == GL20C.GL_SAMPLER_2D_SHADOW;
        int colour = ProgramDirectives.targetIndex(name);
        if (colour >= 0) {
            return new Sampler(Source.COLOR, colour, unit);
        }
        switch (name) {
            case "depthtex0", "gdepthtex":
                return new Sampler(Source.DEPTH, 0, unit);
            case "depthtex1":
                return new Sampler(Source.DEPTH, 1, unit);
            case "depthtex2":
                return new Sampler(Source.DEPTH, 2, unit);
            case "dhDepthTex", "dhDepthTex0":
                return new Sampler(Source.DH_DEPTH, 0, unit);
            case "dhDepthTex1":
                return new Sampler(Source.DH_DEPTH, 1, unit);
            case "noisetex":
                return new Sampler(Source.NOISE, 0, unit);
            case "aetherion_dimension":
                return new Sampler(Source.DIMENSION, 0, unit);
            case "shadowtex0", "shadowtex1", "shadow", "watershadow":
                int depth = name.equals("shadowtex1") || name.equals("shadow") && waterShadow ? 1 : 0;
                return new Sampler(shadowType ? Source.SHADOW_FILTERED : Source.SHADOW, depth, unit);
            case "shadowcolor":
                return new Sampler(Source.SHADOW_COLOR, 0, unit);
            case "normals":
                return new Sampler(Source.NORMALS, 0, unit);
            case "specular":
                return new Sampler(Source.SPECULAR, 0, unit);
            default:
                break;
        }
        if (name.startsWith("shadowcolor")) {
            try {
                int index = Integer.parseInt(name.substring("shadowcolor".length()));
                if (index >= 0 && index < com.NiceMan9018.AetherionCore.aetherion_core.shader.target.ShadowSettings.MAX_COLORS) {
                    return new Sampler(Source.SHADOW_COLOR, index, unit);
                }
            } catch (NumberFormatException ignored) {
                // not a shadow colour
            }
        }
        if (geometry) {
            switch (name) {
                case "aetherion_texture", "gtexture", "tex":
                    return new Sampler(Source.ALBEDO, 0, unit);
                case "lightmap":
                    return new Sampler(Source.LIGHTMAP, 0, unit);
                default:
                    break;
            }
        }
        return null;
    }

    /**
     * Binds every sampler and uploads every value uniform. The program must be in use.
     *
     * @param shadow   this frame's shadow maps, or null (none, or not drawn yet): the defaults
     * @param albedo   texture of the draw (geometry passes), or 0
     * @param lightmap lightmap texture (geometry passes), or 0
     */
    void bind(PackTargets targets, DefaultTextures defaults, @Nullable ShadowTargets shadow, UniformValues uniformValues,
              @Nullable CustomUniforms custom, int albedo, int lightmap) {
        // Before anything is bound: the first use of a texture loads its maps.
        PbrTextures.Maps pbr = samplesPbr && albedo != 0 ? PbrTextures.of(albedo) : null;
        for (Sampler sampler : samplers) {
            if (shadow != null && sampler.source == Source.SHADOW_FILTERED) {
                GL33C.glBindSampler(sampler.unit, shadow.compareSampler(sampler.index));
                boundSampler = true;
            }
            int texture = switch (sampler.source) {
                case COLOR -> targets.has(sampler.index) ? targets.readTexture(sampler.index) : 0;
                case DEPTH -> targets.depthTexture(sampler.index);
                case DH_DEPTH -> {
                    int dhDepth = targets.dhDepth(sampler.index);
                    yield dhDepth != 0 ? dhDepth : defaults.farDepth();
                }
                case NOISE -> targets.noiseTexture();
                case DIMENSION -> targets.dimensionFlagTexture();
                case SHADOW -> shadow != null ? shadow.depthTexture(sampler.index) : defaults.shadowDepth();
                case SHADOW_FILTERED -> shadow != null ? shadow.depthTexture(sampler.index) : defaults.shadowDepthCompare();
                case SHADOW_COLOR -> {
                    int shadowColor = shadow != null ? shadow.colorTexture(sampler.index) : 0;
                    yield shadowColor != 0 ? shadowColor : defaults.white();
                }
                case NORMALS -> pbr != null && pbr.normal() != 0 ? pbr.normal() : defaults.flatNormal();
                case SPECULAR -> pbr != null && pbr.specular() != 0 ? pbr.specular() : defaults.black();
                case ALBEDO -> albedo;
                case LIGHTMAP -> lightmap;
                case CUSTOM, IMAGE -> -1;
            };
            if (sampler.source == Source.IMAGE) {
                bindTexture(sampler.unit, textures.images.target(sampler.index), textures.images.texture(sampler.index));
                continue;
            }
            if (sampler.source == Source.CUSTOM) {
                bindTexture(sampler.unit, textures.target(sampler.index), textures.texture(sampler.index));
                continue;
            }
            bindTexture(sampler.unit, texture);
        }
        for (ImageUnit image : imageUnits) {
            switch (image.source) {
                case PACK -> textures.images.bindImage(image.index, image.unit);
                case COLOR -> bindTargetImage(image.unit, targets.has(image.index) ? targets.readTexture(image.index) : 0);
                case SHADOW_COLOR -> bindTargetImage(image.unit, shadow != null ? shadow.colorTexture(image.index) : 0);
            }
        }
        GlStateManager._activeTexture(GL13C.GL_TEXTURE0);
        try (MemoryStack stack = MemoryStack.stackPush()) {
            FloatBuffer m = stack.mallocFloat(16);
            for (Value value : values) {
                double[] v = value.builtin != null ? value.builtin.readInto(uniformValues, value.scratch)
                        : custom != null ? custom.uniform(value.name) : null;
                if (v != null) {
                    upload(value, v, m);
                }
            }
        }
    }

    private boolean boundSampler;

    /** GlStateManager tracks units 0–11 only (it throws above); the others are bound around its cache. */
    private static final int TRACKED_UNITS = 12;

    /** Self-test only: whether each texture really is on its unit, not just in GlStateManager's cache (B4). */
    private static final boolean VERIFY_BINDS = Boolean.getBoolean("aetherion.selftest");
    public static int verifiedBinds;
    public static int staleBinds;

    /**
     * After another mod bound textures with plain GL calls (Distant Horizons): empties the units
     * GlStateManager tracks, in GL and in its cache. Otherwise it takes a texture for bound that no longer is.
     */
    static void forgetTextures() {
        for (int unit = TRACKED_UNITS - 1; unit >= 0; unit--) {
            GlStateManager._activeTexture(GL13C.GL_TEXTURE0 + unit);
            GL13C.glActiveTexture(GL13C.GL_TEXTURE0 + unit);
            GlStateManager._bindTexture(0);
            GL11C.glBindTexture(GL11C.GL_TEXTURE_2D, 0);
        }
    }

    /** A 1D or 3D texture (custom images): bound to its own target, which GlStateManager does not track. */
    private static void bindTexture(int unit, int target, int texture) {
        if (target == GL11C.GL_TEXTURE_2D) {
            bindTexture(unit, texture);
            return;
        }
        GL13C.glActiveTexture(GL13C.GL_TEXTURE0 + unit);
        GL11C.glBindTexture(target, texture);
        GL13C.glActiveTexture(GlStateManager._getActiveTexture());
    }

    private static void bindTexture(int unit, int texture) {
        if (unit < TRACKED_UNITS) {
            GlStateManager._activeTexture(GL13C.GL_TEXTURE0 + unit);
            GlStateManager._bindTexture(texture);
            if (VERIFY_BINDS) {
                verifiedBinds++;
                staleBinds += GL11C.glGetInteger(GL11C.GL_TEXTURE_BINDING_2D) != texture ? 1 : 0;
            }
            return;
        }
        GL13C.glActiveTexture(GL13C.GL_TEXTURE0 + unit);
        GL11C.glBindTexture(GL11C.GL_TEXTURE_2D, texture);
        GL13C.glActiveTexture(GlStateManager._getActiveTexture()); // back to the unit the cache believes is active
    }

    /** Unbinds the compare sampler objects {@link #bind} put on texture units (vanilla's draws use plain textures). */
    void releaseSamplers() {
        if (!boundSampler) {
            return;
        }
        boundSampler = false;
        for (Sampler sampler : samplers) {
            if (sampler.source == Source.SHADOW_FILTERED) {
                GL33C.glBindSampler(sampler.unit, 0);
            }
        }
    }

    /** Uploads every value once and returns the first GL error, or 0 (compile test). */
    int uploadCheck(UniformValues uniformValues, @Nullable CustomUniforms custom) {
        while (GL11C.glGetError() != GL11C.GL_NO_ERROR) {
            // clear older errors
        }
        GlStateManager._glUseProgram(program);
        int error = GL11C.GL_NO_ERROR;
        try (MemoryStack stack = MemoryStack.stackPush()) {
            FloatBuffer m = stack.mallocFloat(16);
            for (Value value : values) {
                double[] v = value.builtin != null ? value.builtin.readInto(uniformValues, value.scratch)
                        : custom != null ? custom.uniform(value.name) : null;
                if (v != null) {
                    upload(value, v, m);
                    int e = GL11C.glGetError();
                    if (e != GL11C.GL_NO_ERROR && error == GL11C.GL_NO_ERROR) {
                        error = e;
                        unsupplied.add("!" + value.name + " (GL 0x" + Integer.toHexString(e) + ")");
                    }
                }
            }
        }
        GlStateManager._glUseProgram(0);
        return error;
    }

    boolean samplesColor(int target) {
        for (Sampler sampler : samplers) {
            if (sampler.source == Source.COLOR && sampler.index == target) {
                return true;
            }
        }
        return false;
    }

    private static boolean isSampler(int glType) {
        return switch (glType) {
            case GL20C.GL_SAMPLER_1D, GL20C.GL_SAMPLER_2D, GL20C.GL_SAMPLER_3D, GL20C.GL_SAMPLER_CUBE,
                 GL20C.GL_SAMPLER_2D_SHADOW, GL30C.GL_INT_SAMPLER_2D, GL30C.GL_UNSIGNED_INT_SAMPLER_2D,
                 GL30C.GL_SAMPLER_2D_ARRAY, GL30C.GL_SAMPLER_2D_ARRAY_SHADOW, GL30C.GL_INT_SAMPLER_3D,
                 GL30C.GL_UNSIGNED_INT_SAMPLER_3D, GL30C.GL_INT_SAMPLER_1D, GL30C.GL_UNSIGNED_INT_SAMPLER_1D -> true;
            default -> false;
        };
    }

    private static int dimensions(int samplerType) {
        return switch (samplerType) {
            case GL20C.GL_SAMPLER_1D, GL30C.GL_INT_SAMPLER_1D, GL30C.GL_UNSIGNED_INT_SAMPLER_1D -> 1;
            case GL20C.GL_SAMPLER_3D, GL30C.GL_INT_SAMPLER_3D, GL30C.GL_UNSIGNED_INT_SAMPLER_3D -> 3;
            default -> 2;
        };
    }

    /** {@code image1D} .. {@code uimage3D} and the other image types (GL 4.2 enums 0x904C..0x906C). */
    private static boolean isImage(int glType) {
        return glType >= 0x904C && glType <= 0x906C;
    }

    private static boolean isValueType(int glType) {
        return switch (glType) {
            case GL11C.GL_FLOAT, GL20C.GL_FLOAT_VEC2, GL20C.GL_FLOAT_VEC3, GL20C.GL_FLOAT_VEC4,
                 GL11C.GL_INT, GL20C.GL_INT_VEC2, GL20C.GL_INT_VEC3, GL20C.GL_INT_VEC4,
                 GL20C.GL_BOOL, GL20C.GL_BOOL_VEC2, GL20C.GL_BOOL_VEC3, GL20C.GL_BOOL_VEC4,
                 GL11C.GL_UNSIGNED_INT, GL20C.GL_FLOAT_MAT3, GL20C.GL_FLOAT_MAT4 -> true;
            default -> false;
        };
    }

    /** Converts to the type the shader declared (a pack may declare an int value as float). */
    private static void upload(Value b, double[] v, FloatBuffer scratch) {
        int l = b.location;
        switch (b.glType) {
            case GL11C.GL_FLOAT -> GL20C.glUniform1f(l, (float) v[0]);
            case GL20C.GL_FLOAT_VEC2 -> GL20C.glUniform2f(l, (float) at(v, 0), (float) at(v, 1));
            case GL20C.GL_FLOAT_VEC3 -> GL20C.glUniform3f(l, (float) at(v, 0), (float) at(v, 1), (float) at(v, 2));
            case GL20C.GL_FLOAT_VEC4 -> GL20C.glUniform4f(l, (float) at(v, 0), (float) at(v, 1), (float) at(v, 2),
                    (float) at(v, 3));
            case GL11C.GL_INT, GL20C.GL_BOOL, GL11C.GL_UNSIGNED_INT -> GL20C.glUniform1i(l, (int) v[0]);
            case GL20C.GL_INT_VEC2, GL20C.GL_BOOL_VEC2 -> GL20C.glUniform2i(l, (int) at(v, 0), (int) at(v, 1));
            case GL20C.GL_INT_VEC3, GL20C.GL_BOOL_VEC3 -> GL20C.glUniform3i(l, (int) at(v, 0), (int) at(v, 1),
                    (int) at(v, 2));
            case GL20C.GL_INT_VEC4, GL20C.GL_BOOL_VEC4 -> GL20C.glUniform4i(l, (int) at(v, 0), (int) at(v, 1),
                    (int) at(v, 2), (int) at(v, 3));
            case GL20C.GL_FLOAT_MAT4 -> {
                scratch.clear();
                for (int i = 0; i < 16; i++) {
                    scratch.put(i, (float) at(v, i));
                }
                GL20C.glUniformMatrix4fv(l, false, scratch);
            }
            case GL20C.GL_FLOAT_MAT3 -> {
                float[] m3 = new float[9];
                for (int c = 0; c < 3; c++) {
                    for (int r = 0; r < 3; r++) {
                        m3[c * 3 + r] = (float) (v.length == 16 ? v[c * 4 + r] : at(v, c * 3 + r));
                    }
                }
                GL20C.glUniformMatrix3fv(l, false, m3);
            }
            default -> {
            }
        }
    }

    private static double at(double[] v, int i) {
        return i < v.length ? v[i] : 0.0;
    }
}
