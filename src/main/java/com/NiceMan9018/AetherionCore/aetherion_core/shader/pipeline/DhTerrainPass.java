package com.NiceMan9018.AetherionCore.aetherion_core.shader.pipeline;

import com.NiceMan9018.AetherionCore.aetherion_core.shader.glsl.GlslPatcher;
import com.NiceMan9018.AetherionCore.aetherion_core.shader.pack.ProgramDrawState;
import com.NiceMan9018.AetherionCore.aetherion_core.shader.pack.ProgramSource;
import com.NiceMan9018.AetherionCore.aetherion_core.shader.target.PackTargets;
import com.NiceMan9018.AetherionCore.aetherion_core.shader.target.ShadowTargets;
import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.logging.LogUtils;
import java.nio.FloatBuffer;
import java.nio.IntBuffer;
import javax.annotation.Nullable;
import net.minecraft.client.Minecraft;
import net.minecraft.util.Mth;
import org.joml.Matrix4f;
import org.lwjgl.opengl.GL11C;
import org.lwjgl.opengl.GL15C;
import org.lwjgl.opengl.GL20C;
import org.lwjgl.opengl.GL30C;
import org.lwjgl.system.MemoryStack;
import org.slf4j.Logger;

/**
 * Distant Horizons' solid terrain with the pack's {@code dh_terrain} program (IP.6, DH.3), or its water
 * and other translucent blocks with {@code dh_water} (DH.4): into the pack's colour targets, with a
 * depth of its own ({@link DhDepth}), because distant terrain uses other clip planes than the world. Or
 * both into the shadow maps, with {@code dh_shadow} (DH.5). Or DH's boxes, its clouds
 * and beacon beams, with {@code dh_generic} (DH.6). DH keeps its vertex buffers and draw calls;
 * before each buffer this pass puts its program in place of DH's. Names no DH class. Render thread only.
 */
final class DhTerrainPass implements AutoCloseable {
    enum Kind {
        SOLID("dh_terrain"), WATER("dh_water"), SHADOW("dh_shadow"), BOXES("dh_generic");

        final String program;

        Kind(String program) {
            this.program = program;
        }
    }

    private static final Logger LOGGER = LogUtils.getLogger();
    /** DH's own value: how far faces of neighbouring blocks are nudged apart, in blocks. */
    private static final float MICRO_OFFSET = 0.01F;
    private static final int[] DEFAULT_TARGETS = {0};

    private final PackPipeline pipeline;
    private final int program;
    private final int[] drawTargets;
    private final ProgramDrawState drawState;
    private final ProgramBindings bindings;
    private final int modelView;
    private final int projection;
    private final int modelOffset;
    private final int microOffset;
    private final int framebuffer;
    /** {@link Kind#BOXES}: DH leaves the vertex array to the program. */
    private final int vertexArray;
    private final int offsetChunk;
    private final int offsetSubChunk;
    private final int cameraChunk;
    private final int cameraSubChunk;
    private final int skyLight;
    private final int blockLight;
    private final DhDepth depth;
    private final Kind kind;
    @Nullable
    private final ShadowTargets shadow;
    /** The program's textures and uniforms are set for this pass. */
    private boolean bound;

    /**
     * @param shadow the shadow maps, for {@link Kind#SHADOW}
     * @throws IllegalStateException when the program does not compile
     */
    DhTerrainPass(PackPipeline pipeline, ProgramSource source, DhDepth depth, Kind kind, @Nullable ShadowTargets shadow) {
        this.pipeline = pipeline;
        this.depth = depth;
        this.kind = kind;
        this.shadow = shadow;
        program = GeometryLinker.link(source, PackPipeline.maxGlslVersion(pipeline.pack), pipeline.pack.environment().defines(),
                GlslPatcher.Geometry.forDistantHorizons(kind == Kind.BOXES ? GlslPatcher.DhVertices.GENERIC : GlslPatcher.DhVertices.TERRAIN));
        int[] declared = source.directives().renderTargets();
        drawTargets = declared != null ? declared : DEFAULT_TARGETS;
        drawState = ProgramDrawState.of(pipeline.pack.properties(), source.name(), // a fallback brings its own, as Iris
                w -> LOGGER.warn("[{}] {}", pipeline.pack.name(), w));
        bindings = new ProgramBindings(program, pipeline.custom, 0, true, pipeline.textures, "gbuffers");
        modelView = GL20C.glGetUniformLocation(program, "aetherion_g_ModelView");
        projection = GL20C.glGetUniformLocation(program, "aetherion_g_Projection");
        modelOffset = GL20C.glGetUniformLocation(program, "aetherion_dh_ModelOffset");
        microOffset = GL20C.glGetUniformLocation(program, "aetherion_dh_MicroOffset");
        framebuffer = kind == Kind.SHADOW ? 0 : GL30C.glGenFramebuffers();
        vertexArray = kind == Kind.BOXES ? GL30C.glGenVertexArrays() : 0;
        offsetChunk = GL20C.glGetUniformLocation(program, "aetherion_dh_OffsetChunk");
        offsetSubChunk = GL20C.glGetUniformLocation(program, "aetherion_dh_OffsetSubChunk");
        cameraChunk = GL20C.glGetUniformLocation(program, "aetherion_dh_CameraChunk");
        cameraSubChunk = GL20C.glGetUniformLocation(program, "aetherion_dh_CameraSubChunk");
        skyLight = GL20C.glGetUniformLocation(program, "aetherion_dh_SkyLight");
        blockLight = GL20C.glGetUniformLocation(program, "aetherion_dh_BlockLight");
    }

    int framebuffer() {
        return kind == Kind.SHADOW ? shadow.framebuffer() : framebuffer;
    }

    /** Binds the framebuffer with the read sides of the program's targets, like the G-buffer. */
    void bindFramebuffer() {
        if (kind == Kind.SHADOW) {
            GlStateManager._glBindFramebuffer(GL30C.GL_FRAMEBUFFER, shadow.framebuffer());
            shadow.bindForDraw(drawTargets);
            return;
        }
        PackTargets targets = pipeline.targets();
        GlStateManager._glBindFramebuffer(GL30C.GL_FRAMEBUFFER, framebuffer);
        try (MemoryStack stack = MemoryStack.stackPush()) {
            IntBuffer buffers = stack.mallocInt(PackPipeline.MAX_DRAW_BUFFERS);
            for (int i = 0; i < PackPipeline.MAX_DRAW_BUFFERS; i++) {
                int target = i < drawTargets.length ? drawTargets[i] : -1;
                int texture = target >= 0 && PackProgram.isValidTarget(target) && targets.has(target) ? targets.readTexture(target) : 0;
                GL30C.glFramebufferTexture2D(GL30C.GL_FRAMEBUFFER, GL30C.GL_COLOR_ATTACHMENT0 + i, GL11C.GL_TEXTURE_2D, texture, 0);
                buffers.put(i, texture != 0 ? GL30C.GL_COLOR_ATTACHMENT0 + i : GL11C.GL_NONE);
            }
            GL20C.glDrawBuffers(buffers);
        }
        GL30C.glFramebufferTexture2D(GL30C.GL_FRAMEBUFFER, GL30C.GL_DEPTH_ATTACHMENT, GL11C.GL_TEXTURE_2D, depth.all, 0);
        GL11C.glViewport(0, 0, depth.width, depth.height);
    }

    /** DH starts drawing. */
    void begin() {
        bound = false;
    }

    /** Before each of DH's buffers; the offset is the buffer's corner relative to the camera. */
    void beforeBuffer(float x, float y, float z) {
        if (!bound) {
            bound = true;
            bindAll();
        } else {
            GlStateManager._glUseProgram(program); // DH has just put its own in place
        }
        GL20C.glUniform3f(modelOffset, x, y, z);
    }

    /** Before each group of boxes. */
    void bindBoxes() {
        if (!bound) {
            bound = true;
            bindFramebuffer();
            bindAll();
        } else {
            GlStateManager._glUseProgram(program);
        }
        GlStateManager._glBindVertexArray(vertexArray);
    }

    /** The unit box's corners; DH sets up the other attributes, one value per box. */
    void boxCorners(int buffer) {
        GL15C.glBindBuffer(GL15C.GL_ARRAY_BUFFER, buffer);
        GL20C.glVertexAttribPointer(0, 3, GL11C.GL_FLOAT, false, 12, 0L);
        GL20C.glEnableVertexAttribArray(0);
    }

    /** Where a group's boxes count from and the camera, both split into sections so far positions stay exact; its light, 0 to 15. */
    void boxGroup(double x, double y, double z, double cameraX, double cameraY, double cameraZ, int sky, int block) {
        split(offsetChunk, offsetSubChunk, x, y, z);
        split(cameraChunk, cameraSubChunk, cameraX, cameraY, cameraZ);
        GL20C.glUniform1i(skyLight, sky);
        GL20C.glUniform1i(blockLight, block);
    }

    private static void split(int chunk, int rest, double x, double y, double z) {
        int cx = Mth.floor(x / 16.0);
        int cy = Mth.floor(y / 16.0);
        int cz = Mth.floor(z / 16.0);
        GL20C.glUniform3i(chunk, cx, cy, cz);
        GL20C.glUniform3f(rest, (float) (x - cx * 16.0), (float) (y - cy * 16.0), (float) (z - cz * 16.0));
    }

    private void bindAll() {
        var frame = pipeline.worldFrame;
        boolean shadowPass = kind == Kind.SHADOW;
        if (!shadowPass) {
            frame.viewWidth = depth.width;
            frame.viewHeight = depth.height;
        }
        frame.alphaTestRef = drawState.alphaTestRef() != null ? drawState.alphaTestRef() : 0.1F;
        Minecraft.getInstance().gameRenderer.lightTexture().turnOnLightLayer(); // names the light map's texture
        GlStateManager._glUseProgram(program);
        ProgramBindings.forgetTextures(); // DH has bound its own
        PackTargets targets = pipeline.targets();
        if (kind == Kind.WATER) {
            // Packs look up dhDepthTex for reflections while the water is drawn into it: they get the copy.
            targets.dhDepthTexture = depth.solid;
        }
        bindings.bind(targets, pipeline.defaults, shadowPass ? null : pipeline.shadowForSampling(), frame, pipeline.custom,
                pipeline.defaults.white(), RenderSystem.getShaderTexture(2));
        targets.dhDepthTexture = depth.all;
        try (MemoryStack stack = MemoryStack.stackPush()) {
            FloatBuffer m = stack.mallocFloat(16);
            set(modelView, shadowPass ? frame.shadowModelView : frame.modelView, m);
            set(projection, shadowPass ? frame.shadowProjection : frame.dhProjection, m);
        }
        GL20C.glUniform1f(microOffset, MICRO_OFFSET);
        if (kind == Kind.BOXES) {
            RenderSystem.enableBlend(); // DH's blending for them; the end of the terrain's draws may have reset it
            GlStateManager._blendFuncSeparate(GL11C.GL_SRC_ALPHA, GL11C.GL_ONE_MINUS_SRC_ALPHA, GL11C.GL_ONE, GL11C.GL_ONE_MINUS_SRC_ALPHA);
        } else if (kind != Kind.SOLID) {
            RenderSystem.disableCull(); // the surface from below, and every face as a caster, as Iris
        }
        // DH has set its blending by now: none for solid terrain, by alpha for water.
        int[] blend = drawState.blend();
        if (blend == ProgramDrawState.OFF) {
            RenderSystem.disableBlend();
        } else if (blend != null) {
            RenderSystem.enableBlend();
            GlStateManager._blendFuncSeparate(blend[0], blend[1], blend[2], blend[3]);
        }
        PackShaderInstance.applyTargetBlends(drawState, drawTargets);
    }

    /** DH is done. */
    void end() {
        if (!bound) {
            return;
        }
        bound = false;
        bindings.releaseSamplers();
        if (kind == Kind.BOXES) {
            GlStateManager._glBindVertexArray(0);
        }
        if (kind != Kind.SOLID) {
            RenderSystem.enableCull();
        }
        if (kind != Kind.SOLID || drawState.changesBlend()) {
            GL11C.glDisable(GL11C.GL_BLEND); // every draw buffer, also past GlStateManager's cache
            RenderSystem.disableBlend();
            RenderSystem.defaultBlendFunc();
            // Factors set per buffer are not in GlStateManager's cache.
            org.lwjgl.opengl.GL14C.glBlendFuncSeparate(GL11C.GL_SRC_ALPHA, GL11C.GL_ONE_MINUS_SRC_ALPHA, GL11C.GL_ONE, GL11C.GL_ZERO);
        }
    }

    private static void set(int location, Matrix4f matrix, FloatBuffer scratch) {
        if (location >= 0) {
            GL20C.glUniformMatrix4fv(location, false, matrix.get(scratch));
        }
    }

    @Override
    public void close() {
        GL20C.glDeleteProgram(program);
        if (framebuffer != 0) {
            FramebufferBinding.delete(framebuffer);
        }
        if (vertexArray != 0) {
            GlStateManager._glDeleteVertexArrays(vertexArray);
        }
    }
}
