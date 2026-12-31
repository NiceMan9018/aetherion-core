package com.NiceMan9018.AetherionCore.aetherion_core.shader.pipeline;

import com.NiceMan9018.AetherionCore.aetherion_core.Aetherion_core;
import com.NiceMan9018.AetherionCore.aetherion_core.shader.glsl.GlslPatcher;
import com.NiceMan9018.AetherionCore.aetherion_core.shader.pack.ProgramDrawState;
import com.NiceMan9018.AetherionCore.aetherion_core.shader.pack.ProgramSource;
import com.NiceMan9018.AetherionCore.aetherion_core.shader.pack.ShaderPack;
import com.NiceMan9018.AetherionCore.aetherion_core.shader.pack.SourceAssembler;
import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.platform.Window;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.VertexFormat;
import javax.annotation.Nullable;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.FloatBuffer;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.server.packs.resources.ResourceProvider;
import org.joml.Matrix4f;
import org.lwjgl.opengl.GL11C;
import org.lwjgl.opengl.GL14C;
import org.lwjgl.opengl.GL20C;
import org.lwjgl.opengl.GL30C;
import org.lwjgl.system.MemoryStack;

/**
 * A pack's {@code gbuffers_*} program in the shape vanilla draws with (Phase 4b.5): a
 * {@link ShaderInstance}, so every vanilla draw path (render types, {@code VertexBuffer},
 * {@code BufferUploader}, terrain layers) uses it unchanged once {@code RenderSystem.getShader()}
 * hands it out.
 * <ul>
 *   <li>Built through a synthetic {@link ResourceProvider} serving a generated JSON and the
 *       patched GLSL ({@link GlslPatcher} geometry mode for the draw's {@link VertexFormat}).</li>
 *   <li>The JSON declares no samplers and only {@code ChunkOffset} as a uniform (vanilla sets it per
 *       terrain section); everything else is set here, so vanilla never warns about names the pack
 *       does not use.</li>
 *   <li>{@link #setDefaultUniforms} keeps the matrices vanilla passes; {@link #apply} binds the
 *       G-buffer targets the program writes, its samplers (the draw's texture and lightmap included)
 *       and its uniforms.</li>
 * </ul>
 * Render thread only.
 */
final class PackShaderInstance extends ShaderInstance {
    private static final org.slf4j.Logger PACK_LOGGER = com.mojang.logging.LogUtils.getLogger();
    private static final AtomicInteger IDS = new AtomicInteger();
    /** Lightmap coordinates (0..240) → texture coordinates, as the pack format's gl_TextureMatrix[1]. */
    private static final Matrix4f LIGHTMAP_MATRIX = new Matrix4f().translate(8.0F / 256.0F, 8.0F / 256.0F, 0.0F)
            .scale(1.0F / 256.0F);
    private static final Matrix4f IDENTITY = new Matrix4f();

    private final PackPipeline pipeline;
    final String program;
    final int[] drawTargets;
    /** Draws into the shadow maps (the {@code shadow} program, Phase 4b.5d), not the G-buffer. */
    final boolean shadowPass;
    /** The fragment shader also writes the dimension flag (Phase 4b.6b; GlslPatcher.injectFlagOutput). */
    final boolean writesFlag;
    private final int flagValueLocation;
    private final int minLightLocation;
    /** The exit plane of a portal world in terrain programs (GlslPatcher.injectClipDistance), -1 without. */
    final int clipPlaneLocation;
    /** The injected alpha test's threshold (GlslPatcher.injectAlphaTest), -1 if the program has none. */
    private final int alphaTestLocation;
    /** Self-test: programs whose location-0 output could not be found, so no alpha test was injected. */
    static final java.util.Set<String> withoutAlphaTest = java.util.concurrent.ConcurrentHashMap.newKeySet();
    private final ProgramBindings bindings;
    private final Matrix4f modelView = new Matrix4f();
    private final Matrix4f projection = new Matrix4f();
    private final int modelViewLocation;
    private final int projectionLocation;
    private final int colorModulatorLocation;
    private final int[] textureMatrixLocations = new int[3];
    private final int textureMatrix0Location;
    private int lastAlbedo = -1;
    /** The vertices have no texture coordinates (text backgrounds, leashes): the program samples white, as in Iris. */
    private final boolean untextured;
    /** The program reads {@code mc_midTexCoord} or {@code at_tangent}. */
    private final boolean readsQuadData;
    /** Self-test: the threshold the last apply gave the injected alpha test. */
    static float lastAlphaCutoff = Float.NaN;
    /** {@code blend.*} and {@code alphaTest.*} of this program (4b.5c). */
    private final ProgramDrawState drawState;
    /** Blend state saved by {@link #apply} when {@link #drawState} changes it, restored by {@link #clear}. */
    private boolean blendSaved;
    private boolean savedBlend;
    private final int[] savedFactors = new int[4];

    private PackShaderInstance(ResourceProvider provider, ResourceLocation name, VertexFormat format,
                               PackPipeline pipeline, String program, int[] drawTargets, boolean shadowPass,
                               boolean writesFlag)
            throws IOException {
        super(provider, name, format);
        this.pipeline = pipeline;
        this.program = program;
        this.drawTargets = drawTargets;
        this.shadowPass = shadowPass;
        this.writesFlag = writesFlag;
        untextured = !format.getElementAttributeNames().contains("UV0");
        int id = getId();
        readsQuadData = GL20C.glGetAttribLocation(id, "mc_midTexCoord") >= 0 || GL20C.glGetAttribLocation(id, "at_tangent") >= 0;
        bindings = new ProgramBindings(id, pipeline.custom, 0, true, pipeline.textures, "gbuffers");
        modelViewLocation = GL20C.glGetUniformLocation(id, "aetherion_g_ModelView");
        projectionLocation = GL20C.glGetUniformLocation(id, "aetherion_g_Projection");
        colorModulatorLocation = GL20C.glGetUniformLocation(id, "aetherion_g_ColorModulator");
        for (int i = 0; i < 3; i++) {
            textureMatrixLocations[i] = GL20C.glGetUniformLocation(id, "aetherion_TextureMatrix[" + i + "]");
        }
        textureMatrix0Location = GL20C.glGetUniformLocation(id, "aetherion_TextureMatrix0");
        minLightLocation = GL20C.glGetUniformLocation(id, "aetherion_minLight");
        clipPlaneLocation = GL20C.glGetUniformLocation(id, "aetherion_ClipPlane");
        alphaTestLocation = GL20C.glGetUniformLocation(id, GlslPatcher.ALPHA_TEST_UNIFORM);
        flagValueLocation = writesFlag ? GL20C.glGetUniformLocation(id, "aetherion_dimensionValue") : -1;
        drawState = ProgramDrawState.of(pipeline.pack.properties(), program,
                w -> PACK_LOGGER.warn("[{}] {}", pipeline.pack.name(), w));
    }

    /**
     * Compiles {@code source} for vertices of {@code format}, or for Aetherion's extended terrain
     * vertex when {@code format} is null (Phase 4b.5b).
     *
     * @throws IllegalStateException with the pack file and line when it does not compile
     */
    static PackShaderInstance create(PackPipeline pipeline, ProgramSource source, @Nullable VertexFormat vertexFormat) {
        return create(pipeline, source, vertexFormat, false, true);
    }

    /**
     * @param shadowPass draws into the shadow maps: {@code RENDERTARGETS} name shadowcolor numbers
     * @param alphaTest  its draws may have an alpha test; without, one is added only if the pack sets it
     */
    static PackShaderInstance create(PackPipeline pipeline, ProgramSource source, @Nullable VertexFormat vertexFormat,
                                     boolean shadowPass, boolean alphaTest) {
        if (!alphaTest) {
            Float set = ProgramDrawState.of(pipeline.pack.properties(), source.name(), w -> { }).alphaTestRef();
            alphaTest = set != null && set > 0.0F;
        }
        if (flagFits(source, shadowPass)) {
            try {
                return create(pipeline, source, vertexFormat, false, true, alphaTest);
            } catch (IllegalStateException e) {
                // The pack's outputs reach the flag's location (an array of 8, or location 7):
                // this program leaves the flag to the stencil.
            }
        }
        return create(pipeline, source, vertexFormat, shadowPass, false, alphaTest);
    }

    private static boolean flagFits(ProgramSource source, boolean shadowPass) {
        int[] declared = source.directives().renderTargets();
        return !shadowPass && (declared == null || declared.length <= PackPipeline.FLAG_SLOT);
    }

    /** The key {@link #create} is going to look for in {@link ProgramWarmup}; any thread. Null: not a program to compile ahead. */
    @Nullable
    static ProgramWarmup.Key warmKey(ShaderPack pack, ProgramSource source, @Nullable VertexFormat format, boolean shadowPass,
                                     boolean alphaTest) {
        if (source.geometry() != null) {
            return null;
        }
        alphaTest |= alwaysTests(pack, source);
        return key(texts(pack, source, format, flagFits(source, shadowPass), alphaTest), format);
    }

    /** The pack sets an alpha test for this program itself. */
    static boolean alwaysTests(ShaderPack pack, ProgramSource source) {
        Float set = ProgramDrawState.of(pack.properties(), source.name(), w -> { }).alphaTestRef();
        return set != null && set > 0.0F;
    }

    private record Texts(String vertex, String fragment, boolean untested) {
    }

    private static ProgramWarmup.Key key(Texts texts, @Nullable VertexFormat vertexFormat) {
        // Bound as ShaderInstance does it.
        List<ProgramWarmup.Attribute> attributes = new java.util.ArrayList<>();
        for (String name : (vertexFormat == null ? DefaultVertexFormat.BLOCK : vertexFormat).getElementAttributeNames()) {
            attributes.add(new ProgramWarmup.Attribute(attributes.size(), name));
        }
        return new ProgramWarmup.Key(List.of(new ProgramWarmup.Stage(GL20C.GL_VERTEX_SHADER, texts.vertex),
                new ProgramWarmup.Stage(GL20C.GL_FRAGMENT_SHADER, texts.fragment)), attributes);
    }

    private static Texts texts(ShaderPack pack, ProgramSource source, @Nullable VertexFormat vertexFormat, boolean flag, boolean alphaTest) {
        return ProgramWarmup.text(java.util.Arrays.asList("geometry", source, vertexFormat, flag, alphaTest), () -> {
            boolean aetherionTerrain = vertexFormat == null;
            int[] declared = source.directives().renderTargets();
            GlslPatcher.Options options = new GlslPatcher.Options(PackPipeline.maxGlslVersion(pack), declared != null ? declared.length : 1,
                    pack.environment().defines(), aetherionTerrain
                    ? GlslPatcher.Geometry.forAetherionTerrain() : new GlslPatcher.Geometry(vertexFormat.getElementAttributeNames()));
            String vertex = GlslPatcher.patch(source.vertex().text(), GlslPatcher.Stage.VERTEX, options).source();
            if (aetherionTerrain) {
                vertex = GlslPatcher.injectClipDistance(vertex);
            }
            String fragment = GlslPatcher.patch(source.fragment().text(), GlslPatcher.Stage.FRAGMENT, options).source();
            boolean untested = false;
            if (alphaTest) {
                String tested = GlslPatcher.injectAlphaTest(fragment);
                untested = tested == fragment;
                fragment = tested;
            }
            if (flag) {
                fragment = GlslPatcher.injectFlagOutput(fragment, PackPipeline.FLAG_SLOT);
            }
            return new Texts(vertex, fragment, untested);
        });
    }

    private static PackShaderInstance create(PackPipeline pipeline, ProgramSource source,
                                             @Nullable VertexFormat vertexFormat, boolean shadowPass, boolean flag,
                                             boolean alphaTest) {
        boolean aetherionTerrain = vertexFormat == null;
        // Vanilla's block format only names the attributes ShaderInstance binds; the GLSL uses fixed locations.
        VertexFormat format = aetherionTerrain ? DefaultVertexFormat.BLOCK : vertexFormat;
        int[] declared = source.directives().renderTargets();
        int[] drawTargets = declared != null ? declared : new int[]{0};
        if (source.geometry() != null) {
            throw new IllegalStateException(source.name() + ": geometry shaders in gbuffers programs are not supported yet");
        }
        Texts texts = texts(pipeline.pack, source, vertexFormat, flag, alphaTest);
        if (texts.untested) {
            withoutAlphaTest.add(source.name());
        }
        int ready = ProgramWarmup.take(key(texts, vertexFormat));
        if (ready == 0) {
            PACK_LOGGER.info("[{}] {} for {} compiled while drawing", pipeline.pack.name(), source.name(),
                    aetherionTerrain ? "terrain" : format.getElementAttributeNames());
        }
        // Vanilla's constructor compiles what it is given: next to nothing when the program is there already.
        String vertex = ready != 0 ? "#version 150\nvoid main() { gl_Position = vec4(0.0); }\n" : texts.vertex;
        String fragment = ready != 0 ? "#version 150\nvoid main() { }\n" : texts.fragment;

        String id = "pack/" + IDS.incrementAndGet() + "_" + source.name();
        String programName = Aetherion_core.MODID + ":" + id;
        boolean chunkOffset = texts.vertex.contains("uniform vec3 ChunkOffset;");
        String json = "{\"vertex\":\"" + programName + "\",\"fragment\":\"" + programName + "\",\"samplers\":[],"
                + "\"uniforms\":[" + (chunkOffset
                ? "{\"name\":\"ChunkOffset\",\"type\":\"float\",\"count\":3,\"values\":[0.0,0.0,0.0]}" : "") + "]}";
        Map<String, byte[]> files = new HashMap<>();
        files.put("shaders/core/" + id + ".json", json.getBytes(StandardCharsets.UTF_8));
        files.put("shaders/core/" + id + ".vsh", vertex.getBytes(StandardCharsets.UTF_8));
        files.put("shaders/core/" + id + ".fsh", fragment.getBytes(StandardCharsets.UTF_8));
        var packResources = Minecraft.getInstance().getVanillaPackResources();
        ResourceProvider provider = location -> {
            byte[] bytes = location.getNamespace().equals(Aetherion_core.MODID) ? files.get(location.getPath()) : null;
            return bytes == null ? Optional.empty()
                    : Optional.of(new Resource(packResources, () -> new ByteArrayInputStream(bytes)));
        };
        try {
            PrelinkedProgram.pending = ready;
            return new PackShaderInstance(provider, ResourceLocation.fromNamespaceAndPath(Aetherion_core.MODID, id), format,
                    pipeline, source.name(), drawTargets, shadowPass, flag);
        } catch (IOException | RuntimeException e) {
            throw new IllegalStateException(source.name() + " (" + (aetherionTerrain ? "Aetherion terrain" : format)
                    + ") failed: " + readable(e, source), e);
        } finally {
            if (PrelinkedProgram.pending != 0) { // never got to it
                GL20C.glDeleteProgram(ready);
                PrelinkedProgram.pending = 0;
            }
        }
    }

    /** Vanilla's message carries the raw compiler log: map its lines to the pack's files. */
    private static String readable(Throwable e, ProgramSource source) {
        StringBuilder message = new StringBuilder();
        for (Throwable t = e; t != null; t = t.getCause()) {
            if (t.getMessage() != null) {
                message.append(t.getMessage()).append('\n');
            }
        }
        String text = message.toString();
        boolean fragment = text.contains("fragment program");
        SourceAssembler.Assembled assembled = fragment ? source.fragment() : source.vertex();
        int log = text.indexOf(") : ");
        List<String> files = assembled.files();
        return (fragment ? "fragment: " : "vertex: ")
                + PackProgram.mapLog(log >= 0 ? text.substring(log + 4) : text, files);
    }

    @Override
    public void setDefaultUniforms(VertexFormat.Mode mode, Matrix4f frustumMatrix, Matrix4f projectionMatrix, Window window) {
        super.setDefaultUniforms(mode, frustumMatrix, projectionMatrix, window);
        modelView.set(frustumMatrix);
        projection.set(projectionMatrix);
    }

    boolean readsQuadData() {
        return readsQuadData;
    }

    @Override
    public void apply() {
        super.apply();
        if (shadowPass) {
            pipeline.bindShadow(drawTargets);
        } else {
            pipeline.bindGbuffer(drawTargets, writesFlag);
            if (flagValueLocation >= 0) {
                GL30C.glUniform1ui(flagValueLocation, pipeline.currentFlag);
            }
            if (minLightLocation >= 0) {
                GL20C.glUniform2i(minLightLocation, 0, pipeline.minSkyLight);
            }
            pipeline.frame.viewWidth = pipeline.targets().width();
            pipeline.frame.viewHeight = pipeline.targets().height();
        }
        int albedo = RenderSystem.getShaderTexture(0);
        if (albedo != lastAlbedo) {
            lastAlbedo = albedo;
            GlStateManager._bindTexture(albedo);
            pipeline.frame.atlasWidth = GL11C.glGetTexLevelParameteri(GL11C.GL_TEXTURE_2D, 0, GL11C.GL_TEXTURE_WIDTH);
            pipeline.frame.atlasHeight = GL11C.glGetTexLevelParameteri(GL11C.GL_TEXTURE_2D, 0, GL11C.GL_TEXTURE_HEIGHT);
        }
        pipeline.frame.alphaTestRef = drawState.alphaTestRef() != null ? drawState.alphaTestRef() : 0.1F;
        if (alphaTestLocation >= 0) {
            // The pack's alphaTest.<program> wins (off = no test); else the replaced vanilla shader's test.
            Float override = drawState.alphaTestRef();
            float cutoff = PackPipelines.alphaTestOffForTest ? -1.0F
                    : override == null ? pipeline.drawAlphaCutoff : override > 0.0F ? override : -1.0F;
            GL20C.glUniform1f(alphaTestLocation, cutoff);
            lastAlphaCutoff = cutoff;
        }
        bindings.bind(pipeline.targets(), pipeline.defaults, shadowPass ? null : pipeline.shadowForSampling(),
                pipeline.frame, pipeline.custom, untextured ? pipeline.defaults.white() : albedo,
                RenderSystem.getShaderTexture(2));
        try (MemoryStack stack = MemoryStack.stackPush()) {
            FloatBuffer m = stack.mallocFloat(16);
            set(modelViewLocation, modelView, m);
            set(projectionLocation, projection, m);
            set(textureMatrixLocations[0], RenderSystem.getTextureMatrix(), m);
            set(textureMatrix0Location, RenderSystem.getTextureMatrix(), m);
            set(textureMatrixLocations[1], LIGHTMAP_MATRIX, m);
            set(textureMatrixLocations[2], IDENTITY, m);
        }
        if (colorModulatorLocation >= 0) {
            float[] color = RenderSystem.getShaderColor();
            GL20C.glUniform4f(colorModulatorLocation, color[0], color[1], color[2], color[3]);
        }
        applyBlend();
        // Pack attributes vanilla's vertices do not carry: mc_Entity 0 (no material), a tangent along +X.
        GL20C.glVertexAttrib4f(GlslPatcher.EXTRA_ATTRIBUTE_LOCATIONS.get("mc_Entity"), 0.0F, 0.0F, 0.0F, 1.0F);
        GL20C.glVertexAttrib4f(GlslPatcher.EXTRA_ATTRIBUTE_LOCATIONS.get("mc_midTexCoord"), 0.0F, 0.0F, 0.0F, 1.0F);
        GL20C.glVertexAttrib4f(GlslPatcher.EXTRA_ATTRIBUTE_LOCATIONS.get("at_tangent"), 1.0F, 0.0F, 0.0F, 1.0F);
        GL20C.glVertexAttrib4f(GlslPatcher.EXTRA_ATTRIBUTE_LOCATIONS.get("at_midBlock"), 0.0F, 0.0F, 0.0F, 0.0F);
        // Phase 7.3: draws whose vertices carry no recorded ids read the current ones.
        com.NiceMan9018.AetherionCore.aetherion_core.shader.geometry.DrawIds.applyConstant();
    }

    /**
     * The program's {@code blend.*} over the render type's blending. Per-target {@code off} uses
     * {@code glDisablei} on the draw buffers that target sits in.
     */
    private void applyBlend() {
        if (!drawState.changesBlend()) {
            return;
        }
        blendSaved = true;
        savedBlend = GL11C.glIsEnabled(GL11C.GL_BLEND);
        savedFactors[0] = GL11C.glGetInteger(GL14C.GL_BLEND_SRC_RGB);
        savedFactors[1] = GL11C.glGetInteger(GL14C.GL_BLEND_DST_RGB);
        savedFactors[2] = GL11C.glGetInteger(GL14C.GL_BLEND_SRC_ALPHA);
        savedFactors[3] = GL11C.glGetInteger(GL14C.GL_BLEND_DST_ALPHA);
        int[] blend = drawState.blend();
        if (blend == ProgramDrawState.OFF) {
            GL11C.glDisable(GL11C.GL_BLEND);
        } else if (blend != null) {
            GL11C.glEnable(GL11C.GL_BLEND);
            GL14C.glBlendFuncSeparate(blend[0], blend[1], blend[2], blend[3]);
        }
        applyTargetBlends(drawState, drawTargets);
    }

    /**
     * What {@code blend.<program>.<buffer>} says, on the draw buffers those targets sit in. Factors per buffer
     * need OpenGL 4.0 or an extension; without, the last one's factors count for all buffers that blend.
     */
    static void applyTargetBlends(ProgramDrawState drawState, int[] drawTargets) {
        for (int i = 0; i < drawTargets.length; i++) {
            if (drawState.offTargets().contains(drawTargets[i])) {
                GL30C.glDisablei(GL11C.GL_BLEND, i);
                continue;
            }
            int[] own = drawState.targetBlends().get(drawTargets[i]);
            if (own == null) {
                continue;
            }
            GL30C.glEnablei(GL11C.GL_BLEND, i);
            var caps = org.lwjgl.opengl.GL.getCapabilities();
            if (caps.OpenGL40) {
                org.lwjgl.opengl.GL40C.glBlendFuncSeparatei(i, own[0], own[1], own[2], own[3]);
            } else if (caps.GL_ARB_draw_buffers_blend) {
                org.lwjgl.opengl.ARBDrawBuffersBlend.glBlendFuncSeparateiARB(i, own[0], own[1], own[2], own[3]);
            } else {
                GL14C.glBlendFuncSeparate(own[0], own[1], own[2], own[3]);
            }
        }
    }

    /** Puts back what {@link #applyBlend} changed, so vanilla's cached blend state is true again. */
    private void restoreBlend() {
        if (!blendSaved) {
            return;
        }
        blendSaved = false;
        GL14C.glBlendFuncSeparate(savedFactors[0], savedFactors[1], savedFactors[2], savedFactors[3]);
        if (savedBlend) {
            GL11C.glEnable(GL11C.GL_BLEND); // every draw buffer again
        } else {
            GL11C.glDisable(GL11C.GL_BLEND);
        }
    }

    @Override
    public void clear() {
        restoreBlend();
        bindings.releaseSamplers();
        super.clear();
        // Vanilla expects its own framebuffer after a draw; it is bound back when something else needs it (7.2).
        FramebufferBinding.afterPackDraw();
    }

    private static void set(int location, Matrix4f matrix, FloatBuffer scratch) {
        if (location >= 0) {
            GL20C.glUniformMatrix4fv(location, false, matrix.get(scratch));
        }
    }

    List<String> unsupplied() {
        return bindings.unsupplied;
    }
}
