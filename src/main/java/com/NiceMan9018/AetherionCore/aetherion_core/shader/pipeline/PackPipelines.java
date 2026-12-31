package com.NiceMan9018.AetherionCore.aetherion_core.shader.pipeline;

import com.NiceMan9018.AetherionCore.aetherion_core.chunk.TerrainRenderer;
import com.NiceMan9018.AetherionCore.aetherion_core.portal.PortalRenderer;
import com.NiceMan9018.AetherionCore.aetherion_core.shader.ParticleOrdering;
import com.NiceMan9018.AetherionCore.aetherion_core.shader.ShaderPackManager;
import com.NiceMan9018.AetherionCore.aetherion_core.shader.pack.ProgramSet;
import com.NiceMan9018.AetherionCore.aetherion_core.shader.pack.ShaderPack;
import com.NiceMan9018.AetherionCore.aetherion_core.shader.uniform.CustomUniforms;
import com.NiceMan9018.AetherionCore.aetherion_core.shader.uniform.UniformCapture;
import com.NiceMan9018.AetherionCore.aetherion_core.shader.uniform.UniformValues;
import java.util.List;
import java.util.function.ToIntFunction;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.registries.Registries;
import com.mojang.blaze3d.pipeline.RenderTarget;
import com.NiceMan9018.AetherionCore.aetherion_core.shader.geometry.RenderPhase;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.VertexBuffer;
import com.mojang.logging.LogUtils;
import com.NiceMan9018.AetherionCore.aetherion_core.compat.dh.DhCompat;
import javax.annotation.Nullable;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.lwjgl.opengl.GL11C;
import org.lwjgl.opengl.GL20C;
import org.slf4j.Logger;

/**
 * Entry points for {@code LevelRendererMixin}: runs the current pack's {@link PackPipeline} for the
 * player's world. Costs one null check per hook while no pack is loaded. A pipeline that throws is
 * dropped until the pack is loaded again. Render thread only.
 */
public final class PackPipelines {
    private static final Logger LOGGER = LogUtils.getLogger();
    /** Uniform values of the player's world, or while {@link #drawFar} runs of the one behind the portal. */
    private static UniformValues FRAME = new UniformValues();
    /** The dimension {@link #active} draws. */
    private static String activeDimension = "";

    @Nullable
    private static PackPipeline active;
    @Nullable
    private static ShaderPack failedPack;
    private static boolean inFrame;

    /**
     * True while the world is being drawn with a pack that draws geometry: {@code RenderSystem.getShader}
     * then asks {@link #routedShader} (one field read per draw otherwise).
     */
    public static boolean routing;

    /** Star draws given to a pack program since start, for the self-test. */
    public static int starDraws;

    /**
     * The pack program for vanilla's stars, with {@code renderStage} = stars; {@code vanilla} when not
     * routed. Vanilla takes their shader from {@code GameRenderer}, past the
     * {@code RenderSystem.getShader()} swap.
     */
    public static ShaderInstance starShader(ShaderInstance vanilla) {
        if (!routing) {
            return vanilla;
        }
        RenderPhase.overrideStage(RenderPhase.STARS_STAGE);
        try {
            ShaderInstance routed = routedShader(vanilla);
            if (routed == null) {
                return vanilla;
            }
            starDraws++;
            return routed;
        } finally {
            RenderPhase.overrideStage(-1);
        }
    }

    /** For the self-test and F3. */
    public static int framesRun;
    public static int glErrors;

    private PackPipelines() {
    }

    /** Start of {@code renderLevel}. */
    public static void beginLevel(Minecraft minecraft, Camera camera, Matrix4f viewRotation, Matrix4f projection) {
        inFrame = false;
        // Phase 7.3: builders left open by the last frame are not followed into this one.
        com.NiceMan9018.AetherionCore.aetherion_core.shader.geometry.DrawIdRuns.endFrame();
        HandPass.beginFrame();
        PortalRenderer.beginFrame();
        ShaderPack pack = ShaderPackManager.current();
        dhInWater = false;
        DhCompat.syncPack(pack);
        if (pack == null || pack == failedPack || minecraft.level == null) {
            DhCompat.prepare(false);
            closeAll();
            com.NiceMan9018.AetherionCore.aetherion_core.shader.pbr.PbrTextures.clear();
            return;
        }
        if (!activate(pack, minecraft.level)) {
            return;
        }
        warmOwn();
        Vec3 eye = camera.getPosition();
        float partialTick = camera.getPartialTickTime();
        FRAME.beginFrame(viewRotation, projection, eye.x, eye.y, eye.z, minecraft.gameRenderer.getRenderDistance(),
                System.nanoTime());
        if (pack.environment().distantHorizons()) {
            DhCompat.planes(partialTick, FRAME);
        }
        UniformCapture.captureWorld(FRAME, minecraft.level, eye, partialTick);
        UniformCapture.captureViewer(FRAME, minecraft, camera, partialTick);
        FRAME.updateCelestial();
        java.util.Arrays.fill(FRAME.worlds, null); // this frame's portals fill their slots
        guarded(() -> active.beginLevel(minecraft.getMainRenderTarget(), FRAME));
        inFrame = active != null;
        routing = inFrame && active.routing;
        DhCompat.prepare(dhDraws());
    }

    // ---- one pipeline per dimension, and per world behind a portal ---------------------------------

    /** The worlds behind portals, and the one the player left. */
    private static final java.util.List<FarPipeline> FAR = new java.util.ArrayList<>();
    private static java.lang.ref.WeakReference<ClientLevel> activeLevel = new java.lang.ref.WeakReference<>(null);
    /** How long the pipeline of a dimension no open portal leads to is kept. */
    private static final long KEEP_NANOS = 120_000_000_000L;
    /** The same if there is another one of that dimension: they take video memory. */
    private static final long KEEP_FURTHER_NANOS = 20_000_000_000L;
    private static boolean drawingFar;
    private static boolean farFailed;
    private static long farFrame;
    /** Worlds behind portals drawn with a pipeline of their own; dimension changes that found theirs ready (self-test). */
    public static int farWorldsDrawn;
    public static int farPipelinesTaken;

    /**
     * Whether this frame's worlds are drawn by the pack's programs. Unlike {@link #routing} also right before the player's
     * world begins, when the ones behind portals are drawn.
     */
    public static boolean drawsWorlds() {
        return routing || !inFrame && active != null && active.routing && ShaderPackManager.current() == active.pack;
    }

    /** The world behind a portal is being drawn with its own dimension's pipeline. */
    public static boolean drawingFar() {
        return drawingFar;
    }

    /** Makes {@link #active} the pipeline of the player's world: the one that drew it behind a portal, if there is one. */
    private static boolean activate(ShaderPack pack, ClientLevel level) {
        String dimension = level.dimension().location().toString();
        ProgramSet programs = pack.programsFor(dimension);
        if (active != null && active.pack == pack && active.programs == programs && activeDimension.equals(dimension)) {
            if (activeLevel.get() != level) {
                activeLevel = new java.lang.ref.WeakReference<>(level);
            }
            return true;
        }
        if (active != null && active.pack != pack || FAR.stream().anyMatch(far -> far.pack != pack)) {
            closeAll();
        }
        if (active != null) {
            FAR.add(new FarPipeline(active, activeDimension, activeLevel.get()));
            active = null;
        }
        activeDimension = dimension;
        activeLevel = new java.lang.ref.WeakReference<>(level);
        FarPipeline prepared = null;
        for (FarPipeline far : FAR) { // the one that drew this very world, else one of the dimension
            if (far.dimension.equals(dimension) && far.pipeline != null
                    && (prepared == null || far.level.get() == level || !prepared.ready && prepared.level.get() != level)) {
                prepared = far;
            }
        }
        FarPipeline taken = prepared;
        FAR.removeIf(far -> {
            if (far != taken && far.dimension.equals(dimension) && !far.ready) {
                far.close(); // half made, for a portal of the world the player left
                return true;
            }
            return far == taken;
        });
        if (prepared != null) {
            active = prepared.pipeline;
            FRAME = active.worldFrame;
            farPipelinesTaken++;
            return true;
        }
        try {
            CompileThread.available(); // made now, not when the first portal opens: this frame is a long one anyway
            FRAME = new UniformValues();
            active = new PackPipeline(pack, programs, PackPipeline.Analysis.of(pack, programs, FRAME, biomeIds(level)));
            if (active.neededGlsl > 0) { // it would show a black or broken picture
                throw new NeedsNewerGl(active.neededGlsl);
            }
        } catch (RuntimeException e) {
            fail(pack, e);
            return false;
        }
        return true;
    }

    /**
     * Before the player's world is drawn: gets the pipelines of the worlds behind open portals ready, a little every
     * frame. Returns whether such worlds are drawn with their own pipelines at all: not for a pack that tells
     * the worlds apart itself, nor for a portal into the player's own dimension.
     */
    public static boolean prepareFar(Minecraft minecraft, java.util.Collection<ClientLevel> worlds) {
        ShaderPack pack = ShaderPackManager.current();
        if (pack == null || pack == failedPack || minecraft.level == null || !activate(pack, minecraft.level)
                || !farPossible(minecraft)) {
            return false;
        }
        farFrame++;
        long now = System.nanoTime();
        boolean preparing = FAR.stream().anyMatch(FarPipeline::underWay);
        for (ClientLevel world : worlds) {
            String dimension = world.dimension().location().toString();
            if (dimension.equals(activeDimension)) {
                continue;
            }
            FarPipeline far = assigned(pack, world, dimension, worlds);
            far.wanted = now;
            if (far.ready || far.failed || far.underWay() || !preparing) { // one at a time
                preparing |= !far.ready && !far.failed;
                far.prepare(far.ready ? null : biomeIds(minecraft.level), minecraft.getMainRenderTarget());
            }
        }
        java.util.List<FarPipeline> all = List.copyOf(FAR);
        FAR.removeIf(far -> {
            boolean another = far.dimension.equals(activeDimension) || all.stream().anyMatch(other -> other != far && other.ready
                    && other.dimension.equals(far.dimension) && other.wanted > far.wanted);
            if (now - far.wanted < (far.underWay() ? KEEP_NANOS / 12 : another ? KEEP_FURTHER_NANOS : KEEP_NANOS)) {
                return false;
            }
            far.close();
            return true;
        });
        return true;
    }

    /** The pipeline of this world: its own, one whose world is gone, or a new one. */
    private static FarPipeline assigned(ShaderPack pack, ClientLevel world, String dimension, java.util.Collection<ClientLevel> worlds) {
        FarPipeline free = null;
        boolean others = false;
        for (FarPipeline far : FAR) {
            if (!far.dimension.equals(dimension)) {
                continue;
            }
            ClientLevel its = far.level.get();
            if (its == world) {
                return far;
            }
            if (its != null && worlds.contains(its)) {
                others = true;
            } else if (!far.failed && (free == null || far.ready)) {
                free = far;
            }
        }
        if (free == null) {
            free = new FarPipeline(pack, pack.programsFor(dimension), dimension, world);
            free.further = others;
            FAR.add(free);
        } else {
            free.level = new java.lang.ref.WeakReference<>(world);
        }
        return free;
    }

    /** What draws this world: its own pipeline. If there is no memory for one, whichever of the dimension is not in use. */
    @Nullable
    private static FarPipeline drawing(ClientLevel world) {
        FarPipeline its = null;
        for (FarPipeline far : FAR) {
            if (far.level.get() == world) {
                its = far;
            }
        }
        if (its != null && its.failed && its.further) {
            for (FarPipeline far : FAR) {
                if (far.ready && far.drawnFrame != farFrame && far.dimension.equals(its.dimension)) {
                    return far;
                }
            }
        }
        return its;
    }

    /** The player's own world, for the programs it has not needed yet: compiled ahead too, not in the frame that needs them. */
    @javax.annotation.Nullable
    private static FarPipeline own;

    private static void warmOwn() {
        if (!CompileThread.available() || !active.routing || FAR.stream().anyMatch(FarPipeline::underWay)) {
            return;
        }
        if (own == null || own.pipeline != active) {
            own = new FarPipeline(active, activeDimension, null);
        }
        own.catchUp();
    }

    private static boolean farPossible(Minecraft minecraft) {
        return active != null && active.routing && !active.multiWorld
                && minecraft.options.graphicsMode().get() != net.minecraft.client.GraphicsStatus.FABULOUS;
    }

    /** Whether the pipeline for a world behind a portal is still being made; until then it is drawn with the player's. */
    public static boolean farPending(ClientLevel world) {
        Minecraft minecraft = Minecraft.getInstance();
        ShaderPack pack = ShaderPackManager.current();
        if (pack == null || pack == failedPack || !farPossible(minecraft)) {
            return false;
        }
        String dimension = world.dimension().location().toString();
        FarPipeline far = drawing(world);
        return !dimension.equals(activeDimension) && (far == null || !far.ready && !far.failed);
    }

    /** Whether {@link #drawFar} can draw this world now; to be asked for the nearest first. */
    public static boolean farReady(ClientLevel world) {
        FarPipeline far = drawing(world);
        return far != null && far.ready && far.drawnFrame != farFrame;
    }

    /** What is drawn of a world behind a portal, in this order. */
    public interface FarPasses {
        void sky();

        void shadows();

        void opaque();

        void translucent();
    }

    /**
     * Draws a world behind a portal as if it were the player's: its own dimension's programs from the shadow map to the
     * final pass, with its own time, fog and history, into the current main render target.
     *
     * @param position the virtual camera
     * @param look     where it looks
     * @param medium   what its eye is in
     * @return false if that failed; the pipeline is gone then
     */
    public static boolean drawFar(ClientLevel level, Vec3 position, Vec3 look, net.minecraft.world.level.material.FogType medium,
                                  Matrix4f modelView, Matrix4f projection,
                                  com.NiceMan9018.AetherionCore.aetherion_core.chunk.FogParams fog, Camera viewer, float partialTick,
                                  int radius, FarPasses passes) {
        FarPipeline far = drawing(level);
        if (far == null || !far.ready) {
            return false;
        }
        far.drawnFrame = farFrame;
        PackPipeline near = active;
        UniformValues nearFrame = FRAME;
        boolean nearInFrame = inFrame;
        boolean nearRouting = routing;
        Minecraft minecraft = Minecraft.getInstance();
        RenderTarget target = minecraft.getMainRenderTarget();
        active = far.pipeline;
        FRAME = active.worldFrame;
        drawingFar = true;
        farFailed = false;
        try {
            FRAME.beginFrame(modelView, projection, position.x, position.y, position.z, radius * 16.0F, System.nanoTime());
            UniformCapture.captureWorld(FRAME, level, position, partialTick);
            UniformCapture.captureViewer(FRAME, minecraft, viewer, partialTick);
            FRAME.isEyeInWater = switch (medium) {
                case WATER -> 1;
                case LAVA -> 2;
                case POWDER_SNOW -> 3;
                default -> 0;
            };
            FRAME.eyePosition.set(position.x, position.y, position.z);
            FRAME.playerLookVector.set((float) look.x, (float) look.y, (float) look.z);
            FRAME.fogColor.set(fog.color[0], fog.color[1], fog.color[2], fog.color[3]);
            FRAME.fogStart = fog.start;
            FRAME.fogEnd = fog.end;
            FRAME.fogShape = fog.cylinder() ? 1 : 0;
            FRAME.fogDensity = 0.0F;
            FRAME.updateCelestial();
            java.util.Arrays.fill(FRAME.worlds, null);
            guarded(() -> active.beginLevel(target, FRAME));
            inFrame = true;
            routing = !farFailed;
            passes.sky();
            if (!farFailed) {
                passes.shadows();
            }
            if (!farFailed) {
                passes.opaque();
                guarded(() -> active.afterOpaque(target, FRAME));
            }
            if (!farFailed) {
                passes.translucent();
                routing = false;
                guarded(() -> active.endLevel(target, FRAME, 0));
            }
        } catch (RuntimeException e) {
            fail(far.pack, e);
        } finally {
            FramebufferBinding.restoreMain();
            active = near;
            FRAME = nearFrame;
            inFrame = nearInFrame;
            routing = nearRouting;
            drawingFar = false;
        }
        if (farFailed) {
            far.failed = true;
            far.close();
            return false;
        }
        farWorldsDrawn++;
        return true;
    }

    // ---- Distant Horizons (IP.6), called by its hooks ----------------------------------------------

    /** DH has drawn since {@link #afterDistantHorizons}. */
    private static boolean dhDrew;

    /** The pack draws DH's terrain in this frame. */
    public static boolean dhDraws() {
        return inFrame && active != null && active.dhTerrain != null;
    }

    /** The pass DH is in: its water, or its solid terrain. */
    private static boolean dhInWater;

    /** The pack draws DH's water in this frame. */
    public static boolean dhDrawsWater() {
        return dhDraws() && active.dhWater != null;
    }

    private static DhTerrainPass dhPass() {
        return dhDrawsShadow() ? active.dhShadow : dhInWater ? active.dhWater : active.dhTerrain;
    }

    /** DH is drawing into the pack's shadow maps right now (DH.5). */
    public static boolean dhDrawsShadow() {
        return renderingShadowPass && dhDraws() && active.dhShadow != null;
    }

    /** The running pack takes DH's terrain into its shadow maps (self-test). */
    public static boolean hasDhShadow() {
        return active != null && active.dhShadow != null;
    }

    /** The running pack has a working {@code dh_terrain}; also between frames (self-test). */
    public static boolean hasDhTerrain() {
        return active != null && active.dhTerrain != null;
    }

    public static int dhFramebuffer() {
        return dhDraws() ? dhPass().framebuffer() : 0;
    }

    public static void dhBindFramebuffer() {
        if (dhDraws()) {
            dhPass().bindFramebuffer();
        }
    }

    public static void dhBegin(boolean water) {
        dhInWater = water && dhDrawsWater();
        if (dhDraws()) {
            dhDrew |= !dhDrawsShadow(); // the shadow pass cleans up after itself
            dhPass().begin();
        }
    }

    public static void dhBeforeBuffer(float x, float y, float z) {
        if (dhDraws()) {
            dhPass().beforeBuffer(x, y, z);
        }
    }

    public static void dhEnd() {
        if (dhDraws()) {
            dhPass().end();
        }
        dhInWater = false;
    }

    // DH's boxes: clouds and beacon beams (DH.6), drawn after its solid terrain.

    /** The pack draws DH's boxes right now. Not into the shadow maps: Iris would, with the camera's program. */
    public static boolean dhDrawsBoxes(boolean clouds) {
        return dhDraws() && !renderingShadowPass && active.dhBoxes != null && (!clouds || active.dhClouds);
    }

    public static void dhBindBoxes() {
        if (dhDrawsBoxes(false)) {
            dhPass().end();
            active.dhBoxes.bindBoxes();
        }
    }

    public static void dhBoxCorners(int buffer) {
        if (dhDrawsBoxes(false)) {
            active.dhBoxes.boxCorners(buffer);
        }
    }

    public static void dhBoxGroup(double x, double y, double z, double cameraX, double cameraY, double cameraZ, int sky, int block) {
        if (dhDrawsBoxes(false)) {
            active.dhBoxes.boxGroup(x, y, z, cameraX, cameraY, cameraZ, sky, block);
        }
    }

    /** Terrain may follow: its framebuffer again, and it binds the rest itself. */
    public static void dhEndBoxes() {
        if (dhDrawsBoxes(false)) {
            active.dhBoxes.end();
            dhPass().bindFramebuffer();
        }
    }

    /** Before the terrain layer DH drew in front of: vanilla's framebuffer again. */
    public static void afterDistantHorizons() {
        if (dhDrew) {
            dhDrew = false;
            ProgramBindings.forgetTextures();
            Minecraft.getInstance().getMainRenderTarget().bindWrite(false);
        }
    }

    /** The pack program for a vanilla shader in the current phase, or null to keep vanilla's. */
    @Nullable
    public static ShaderInstance routedShader(ShaderInstance vanilla) {
        PackPipeline pipeline = active;
        if (pipeline == null || vanilla instanceof PackShaderInstance) {
            return null;
        }
        try {
            return pipeline.shaderFor(vanilla, RenderPhase.current());
        } catch (RuntimeException e) {
            routing = false;
            fail(pipeline.pack, e);
            return null;
        }
    }

    /** Where a {@link #terrainShader} takes its clip plane, -1 if it does not. */
    public static int clipPlaneLocation(ShaderInstance shader) {
        return shader instanceof PackShaderInstance pack ? pack.clipPlaneLocation : -1;
    }

    /**
     * The pack program for Aetherion's terrain layer drawn with vanilla shader {@code vanillaShader}'s
     * role, compiled for the extended terrain vertex (Phase 4b.5b); null to draw it with Aetherion's own.
     */
    @Nullable
    public static ShaderInstance terrainShader(String vanillaShader) {
        PackPipeline pipeline = active;
        if (pipeline == null) {
            return null;
        }
        try {
            return pipeline.terrainShaderFor(vanillaShader, RenderPhase.current());
        } catch (RuntimeException e) {
            routing = false;
            fail(pipeline.pack, e);
            return null;
        }
    }

    /**
     * The shadow pass (Phase 4b.5d), after the player's terrain renderer set up its frame and before
     * any terrain is drawn. Only Aetherion's terrain with the extended vertex can be drawn into it.
     */
    public static void renderShadows(TerrainRenderer terrain, Vec3 camera) {
        if (inFrame && routing && terrain.extendedVertices()) {
            float partialTick = Minecraft.getInstance().getTimer().getGameTimeDeltaPartialTick(false);
            renderingShadowPass = true;
            try {
                guarded(() -> active.renderShadows(terrain, camera, partialTick));
            } finally {
                renderingShadowPass = false;
            }
        }
    }

    /** Set for the whole shadow pass (terrain, entities, block entities): the Iris API reports it. */
    private static boolean renderingShadowPass;

    /** Whether the pack's shadow pass is drawing right now (the Iris API layer asks). */
    public static boolean renderingShadowPass() {
        return renderingShadowPass;
    }

    /** The running pack's {@code sunPathRotation} constant in degrees, 0 without a pack. */
    public static float sunPathRotation() {
        PackPipeline pipeline = active;
        return pipeline == null ? 0.0F : pipeline.worldFrame.sunPathRotation;
    }

    /** Shadow map resolution of the running pack, 0 without a shadow pass (self-test). */
    public static int shadowResolution() {
        return active == null ? 0 : active.shadowResolution();
    }

    /** Vanilla's round entity shadows left out and drawn since start, for the self-test. */
    public static int roundShadowsLeftOut;
    public static int roundShadowsDrawn;

    /** Whether the running pack has a shadow pass, which takes the place of vanilla's round entity shadows. */
    public static boolean replacesEntityShadows() {
        return shadowResolution() > 0;
    }

    /** Shadow passes run since the pipeline was built, and the last one's draw commands (self-test). */
    public static int[] shadowStats() {
        return active == null ? new int[4]
                : new int[]{active.shadowPasses, active.shadowCommands, active.shadowEntityCount, active.shadowRebuilds};
    }

    /** Block entities the last shadow pass drew (self-test). */
    public static int shadowBlockEntities() {
        return ShadowEntities.lastBlockEntities;
    }

    /** Self-test: {@code shadowEntities} of the active pack, as if its properties said so; returns the previous value. */
    public static boolean setShadowEntities(boolean on) {
        return active != null && active.setShadowEntities(on);
    }

    /** 9.1: draws the last shadow pass issued for entities (self-test, benchmark). */
    /** 9.2: the shadow pass skips sections whose shadow cannot reach the camera's view (off: A/B and self-test). */
    public static volatile boolean shadowViewCulling = true;

    /**
     * Custom images and compute programs ({@code IRIS_FEATURE_CUSTOM_IMAGES}). Off: packs load without
     * the flag and take their fallbacks (A/B and the self-test's negative control; reload the pack after
     * changing it).
     */
    public static volatile boolean customImages = true;

    /** Whether packs get custom images and compute programs now: switched on and the context can (GL 4.3 + clear texture). */
    public static boolean customImagesActive() {
        return customImages && PackImageSet.supported();
    }

    /**
     * Shader storage buffers ({@code IRIS_FEATURE_SSBO}). Off: packs load without the flag and get no
     * buffers (A/B and the self-test's negative control; reload the pack after changing it).
     */
    public static volatile boolean storageBuffers = true;

    /** Whether packs get shader storage buffers now: switched on and the context has them (GL 4.3). */
    public static boolean storageBuffersActive() {
        return storageBuffers && PackBufferSet.supported();
    }

    /** Self-test: the first {@code count} unsigned ints of storage buffer {@code index} of the active pipeline; null without it. */
    @Nullable
    public static int[] readStorageBuffer(int index, int count) {
        PackPipeline pipeline = active;
        return pipeline == null ? null : pipeline.buffers.readUints(index, count);
    }

    /** Self-test: {buffers made, times bound, bytes} of the active pipeline, and the size of each index 0 to 8 after them. */
    public static long[] storageBufferStats() {
        PackPipeline pipeline = active;
        long[] out = new long[3 + 9];
        if (pipeline == null) {
            return out;
        }
        out[0] = pipeline.buffers.created();
        out[1] = pipeline.buffers.binds;
        out[2] = pipeline.buffers.bytes();
        for (int i = 0; i < 9; i++) {
            out[3 + i] = pipeline.buffers.size(i);
        }
        return out;
    }

    /** Why the active pipeline's storage buffers were not made (SB.3), or null. */
    @Nullable
    public static String storageBufferRefusal() {
        PackPipeline pipeline = active;
        return pipeline == null ? null : pipeline.buffers.refusal();
    }

    /** Self-test: the last refusal of any pipeline's storage buffers, or null; cleared by the call. */
    @Nullable
    public static String takeLastStorageBufferRefusal() {
        String last = PackBufferSet.lastRefusal;
        PackBufferSet.lastRefusal = null;
        return last;
    }

    /** Storage buffers not yet given back, over every pipeline ever built: {buffers, bytes} (a leak check). */
    public static long[] liveStorageBuffers() {
        return new long[] {PackBufferSet.liveBuffers(), PackBufferSet.liveBytes()};
    }

    /**
     * The game is about to delete this depth buffer of a render target: no pipeline may keep it alive.
     *
     * @return whether one had it
     */
    public static boolean letGoOfDepth(int depthTexture) {
        return pipelines().filter(pipeline -> pipeline.letGoOfDepth(depthTexture)).count() > 0;
    }

    /** Self-test. */
    public static boolean holdsDepth(int depthTexture) {
        return pipelines().anyMatch(pipeline -> pipeline.holdsDepth(depthTexture));
    }

    private static java.util.stream.Stream<PackPipeline> pipelines() {
        return java.util.stream.Stream.concat(java.util.stream.Stream.ofNullable(active),
                FAR.stream().map(far -> far.pipeline).filter(java.util.Objects::nonNull));
    }

    /** Storage buffers and their bytes held by the pipelines of worlds behind portals (self-test). */
    public static long[] farStorageBuffers() {
        long[] out = new long[2];
        for (FarPipeline far : FAR) {
            if (far.pipeline != null) {
                out[0] += far.pipeline.buffers.created();
                out[1] += far.pipeline.buffers.bytes();
            }
        }
        return out;
    }

    /** F3: the active pack's custom image and storage buffer memory, or null when it has neither. */
    @Nullable
    public static String packMemoryLine() {
        PackPipeline pipeline = active;
        if (pipeline == null || pipeline.images.isEmpty() && pipeline.buffers.isEmpty()) {
            return null;
        }
        String line = String.format(java.util.Locale.ROOT, "Pack memory: images %.1f MiB, storage buffers %d (%.1f MiB)",
                pipeline.images.bytes() / 1048576.0, pipeline.buffers.created(), pipeline.buffers.bytes() / 1048576.0);
        long free = VideoMemory.availableBytes();
        if (free >= 0L) {
            line += String.format(java.util.Locale.ROOT, "; %d MiB video memory free", free >> 20);
        }
        String refusal = pipeline.buffers.refusal();
        return refusal == null ? line : line + "; not made: " + refusal;
    }

    /** Self-test: an R32UI custom image of the active pipeline, read back; null without one of that name. */
    @Nullable
    public static int[] readCustomImage(String name) {
        PackPipeline pipeline = active;
        return pipeline == null ? null : pipeline.images.readUints(name);
    }

    /** Self-test: {images created, frames whose images were cleared, compute programs, dispatches} of the active pipeline. */
    public static int[] customImageStats() {
        PackPipeline pipeline = active;
        if (pipeline == null) {
            return new int[4];
        }
        int created = 0;
        for (int i = 0; i < pipeline.images.declared().all().size(); i++) {
            if (pipeline.images.texture(i) != 0) {
                created++;
            }
        }
        int programs = 0;
        int dispatches = 0;
        for (List<PackComputeProgram> list : pipeline.computes.values()) {
            programs += list.size();
            for (PackComputeProgram program : list) {
                dispatches += program.dispatches;
            }
        }
        return new int[]{created, pipeline.images.clears, programs, dispatches};
    }

    /** Self-test: the direction towards the light (sun or moon) of the last frame, or null without a pack. */
    @Nullable
    public static org.joml.Vector3f towardLight() {
        PackPipeline pipeline = active;
        if (pipeline == null || pipeline.frame == null) {
            return null;
        }
        org.joml.Matrix4f view = pipeline.frame.shadowModelView;
        return new org.joml.Vector3f(view.m02(), view.m12(), view.m22()).normalize();
    }

    /** Self-test: true restores the old mipmap rule (every pass that samples a target flagged anywhere). */
    public static volatile boolean mipmapEveryReaderForTest;

    /** Self-test: colour-target mipmap generations in the last whole frame, or -1 without a pack. */
    public static int mipmapGenerationsLastFrame() {
        PackPipeline pipeline = active;
        return pipeline == null ? -1 : pipeline.lastFrameMipmaps;
    }

    /** Self-test: shadow passes (= frames), depth copies, targets kept by swapping and by copying, since the pipeline was built. */
    public static int[] copyStats() {
        PackPipeline pipeline = active;
        return pipeline == null ? new int[4] : new int[]{pipeline.shadowPasses, pipeline.targets().depthCopies,
                pipeline.targets().carrySwaps, pipeline.targets().carryCopies};
    }

    /** Scene profile: the active pack's full-screen passes, their targets and sizes. */
    public static java.util.List<String> describePasses() {
        PackPipeline pipeline = active;
        return pipeline == null ? java.util.List.of() : pipeline.describePasses();
    }

    /** Self-test, scene profile: sections the last shadow command build left out for the camera's view. */
    public static int shadowViewCulled() {
        TerrainRenderer terrain = TerrainRenderer.primary();
        return terrain == null ? 0 : terrain.shadowViewCulled;
    }

    /** Self-test: the active pack's own textures: declared, images uploaded, program samplers reading them. */
    public static int[] packTextures() {
        PackPipeline pipeline = active;
        return pipeline == null ? new int[3]
                : new int[]{pipeline.textures.declared(), pipeline.textures.uploaded, pipeline.textures.boundSamplers};
    }

    public static int shadowEntityDraws() {
        return ShadowEntities.lastDraws;
    }

    /** 9.1: a buffer per render type for shadow entities (true), or vanilla's shared buffer (self-test, benchmark). */
    public static void setGroupShadowEntities(boolean on) {
        ShadowEntities.groupByType = on;
    }

    /** A shadow map after the last frame: 0..7 = shadowcolor, -1/-2 = shadowtex0/1 (self-test; stalls). */
    @Nullable
    public static TargetImage readShadow(int index) {
        return active == null ? null : active.readShadow(index);
    }

    // ---- portal worlds (Phase 4b.6) ---------------------------------------------------------------

    private static final java.util.Map<Object, UniformValues> PORTAL_FRAMES = new java.util.WeakHashMap<>();

    /**
     * A portal world is about to be drawn into the G-buffer: until {@link #endPortalWorld}, geometry
     * programs read its uniforms (time, sky, weather, biome, fog, camera and matrices of its virtual
     * camera) instead of the player's world's, and no shadow map (it belongs to the player's world).
     *
     * @param key       identifies the world across frames (its smoothed values and previous matrices)
     * @param modelView its camera rotation
     */
    public static void beginPortalWorld(Object key, int flag, ClientLevel level, Vec3 position, Matrix4f modelView,
                                        Matrix4f projection, com.NiceMan9018.AetherionCore.aetherion_core.chunk.FogParams fog,
                                        Camera viewer, float partialTick, int radius) {
        PackPipeline pipeline = active;
        if (!routing || pipeline == null) {
            return;
        }
        UniformValues values = PORTAL_FRAMES.computeIfAbsent(key, k -> new UniformValues());
        UniformValues.copyConstants(FRAME, values);
        values.beginFrame(modelView, projection, position.x, position.y, position.z, radius * 16.0F, System.nanoTime());
        UniformCapture.captureWorld(values, level, position, partialTick);
        UniformCapture.captureViewer(values, Minecraft.getInstance(), viewer, partialTick);
        values.fogColor.set(fog.color[0], fog.color[1], fog.color[2], fog.color[3]);
        values.fogStart = fog.start;
        values.fogEnd = fog.end;
        values.fogShape = fog.cylinder() ? 1 : 0;
        values.centerDepth = FRAME.centerDepth;
        values.updateCelestial();
        values.updateSmoothed();
        if (flag > 0 && flag < UniformValues.MAX_WORLDS) {
            FRAME.worlds[flag] = values; // full-screen passes find it by flag value
        }
        pipeline.frame = values;
        pipeline.currentFlag = flag;
        // A pack that cannot tell worlds apart lights the portal world as the player's: without sky
        // light there it would be near black, so it gets a floor.
        pipeline.minSkyLight = !pipeline.multiWorld && !values.hasSkyLight ? PackPipeline.PORTAL_SKY_LIGHT_FLOOR : 0;
    }

    /** Back to the player's world's uniforms. */
    public static void endPortalWorld() {
        PackPipeline pipeline = active;
        if (pipeline != null) {
            pipeline.frame = pipeline.worldFrame;
            pipeline.currentFlag = 0;
            pipeline.minSkyLight = 0;
        }
    }

    /**
     * Inside the current stencil mask, G-buffer targets back to their clear values (a portal world's
     * sky pixels, Phase 4b.6b). Leaves the main framebuffer bound.
     */
    public static void clearPortalPixels() {
        PackPipeline pipeline = active;
        if (pipeline != null) {
            pipeline.clearPortalPixels();
            Minecraft.getInstance().getMainRenderTarget().bindWrite(false);
        }
    }

    /** The dimension flag of the last frame (self-test; stalls). */
    @Nullable
    public static int[] readFlag() {
        return active == null ? null : active.readFlag();
    }

    /** Binds the G-buffer with only colortex0 drawn to: a portal world's sky (Phase 4b.6). */
    public static void bindGbufferColor() {
        PackPipeline pipeline = active;
        if (pipeline != null) {
            pipeline.bindGbuffer(new int[]{0});
        }
    }

    /** The uniform values a portal world's geometry was last drawn with (self-test). */
    @Nullable
    public static UniformValues portalValues(Object key) {
        return PORTAL_FRAMES.get(key);
    }

    /** After the opaque world and portals, before any particle. */
    public static void markPortals(Minecraft minecraft) {
        opaqueDone = false;
        if (inFrame && PortalRenderer.portalsDrawn > 0) {
            guarded(() -> active.markPortals(minecraft.getMainRenderTarget(), PortalRenderer.portalsDrawn));
        }
    }

    /** After the opaque world, portals and the particles drawn with them, before translucents. */
    public static void afterOpaque(Minecraft minecraft) {
        opaqueDone = true;
        if (inFrame) {
            UniformCapture.captureVanillaFog(FRAME);
            guarded(() -> active.afterOpaque(minecraft.getMainRenderTarget(), FRAME));
        }
    }

    /** {@link #afterOpaque} ran this frame ({@code deferred} is done). */
    private static boolean opaqueDone;
    /** Particle passes under a pack since start: {before {@code deferred}, after it}, for the self-test. */
    public static final int[] particlePasses = new int[2];

    /** Where the running pack wants particles (IP.5); vanilla's order without one. */
    public static ParticleOrdering particleOrdering() {
        return inFrame && active != null ? active.particleOrdering : ParticleOrdering.MIXED;
    }

    public static void countParticlePass() {
        if (inFrame) {
            particlePasses[opaqueDone ? 1 : 0]++;
        }
    }

    /** End of {@code renderLevel}. */
    public static void endLevel(Minecraft minecraft) {
        routing = false;
        if (!inFrame) {
            return;
        }
        inFrame = false;
        guarded(() -> active.endLevel(minecraft.getMainRenderTarget(), FRAME, PortalRenderer.portalsDrawn));
        if (active != null) {
            framesRun++;
        }
    }

    /** {@code BIOME_*} constant → biome id in this level's registry (computed once per pipeline). */
    private static ToIntFunction<String> biomeIds(ClientLevel level) {
        java.util.Map<String, Integer> ids = new java.util.HashMap<>();
        var registry = level.registryAccess().registryOrThrow(Registries.BIOME);
        for (var key : registry.keySet()) {
            ids.put(CustomUniforms.biomeConstant(key.getNamespace(), key.getPath()), registry.getId(registry.get(key)));
        }
        return name -> ids.getOrDefault(name, -1);
    }

    /** Values the custom uniforms currently hold (self-test). */
    @Nullable
    public static double[] customUniform(String name) {
        return active == null ? null : active.custom.uniform(name);
    }

    /** The centre pixel of a colour target's read side, as floats (self-test). */
    @Nullable
    public static float[] readTargetPixel(int target) {
        return readTargetPixel(target, 0.5F, 0.5F);
    }

    /** One pixel of a target after the last frame, at fractions of the screen from the top-left. */
    public static float[] readTargetPixel(int target, float fx, float fy) {
        return active == null ? null : active.readPixel(target, fx, fy);
    }

    /** Whether the last frame's world draws went through the pack (it has gbuffers programs). */
    public static boolean routing() {
        return active != null && active.routing;
    }

    /** A target's pixels: RGBA floats, rows from the bottom. */
    public record TargetImage(int width, int height, float[] data) {
        /** True if some pixel satisfies {@code test(r, g, b, a)}. */
        public boolean any(PixelTest test) {
            for (int i = 0; i < data.length; i += 4) {
                if (test.test(data[i], data[i + 1], data[i + 2], data[i + 3])) {
                    return true;
                }
            }
            return false;
        }
    }

    @FunctionalInterface
    public interface PixelTest {
        boolean test(float r, float g, float b, float a);
    }

    /** A whole target after the last frame (self-test). */
    @Nullable
    public static TargetImage readTarget(int target) {
        return active == null ? null : active.readImage(target);
    }

    /** Geometry programs compiled so far (one per program and vertex format). */
    public static int geometryCompiled() {
        return active == null ? 0 : active.geometryCompiled();
    }

    /** Geometry programs that failed ("program|format"). */
    public static java.util.List<String> geometryFailures() {
        return active == null ? java.util.List.of() : active.geometryFailures();
    }

    /** Whether {@code shader} is one of a pack's geometry programs (Phase 7.3: those read the per-vertex draw ids). */
    public static boolean isPackProgram(@Nullable net.minecraft.client.renderer.ShaderInstance shader) {
        return shader instanceof PackShaderInstance;
    }

    /** Whether it is a pack program that reads its quads' texture centres or tangents. */
    public static boolean readsQuadData(@Nullable net.minecraft.client.renderer.ShaderInstance shader) {
        return shader instanceof PackShaderInstance pack && pack.readsQuadData();
    }

    /** The player's world's uniform values (self-test, read-only use). */
    public static UniformValues values() {
        return FRAME;
    }

    /** Self-test (negative control): the injected alpha test is told "no test" on every draw. */
    public static boolean alphaTestOffForTest;

    /** Self-test: pack programs compiled without the injected alpha test (location 0 not found). */
    public static java.util.Set<String> programsWithoutAlphaTest() {
        return java.util.Set.copyOf(PackShaderInstance.withoutAlphaTest);
    }

    /** Self-test: the threshold the last pack draw gave its alpha test (NaN before any). */
    public static float lastAlphaCutoff() {
        return PackShaderInstance.lastAlphaCutoff;
    }

    /** Self-test: the width of the pack's targets, or 0 without a pipeline. */
    /** Self-test: textures left with mipmap filtering after the frame; -1 without a pipeline. */
    public static int mipmapFilteredTextures() {
        return active == null ? -1 : active.targets().mipmapFilteredTextures();
    }

    public static int targetWidth() {
        return active == null ? 0 : active.targets().width();
    }

    /** Whether the pack's shadow pass is drawing right now (Flywheel asks, Phase 5.2). */
    public static boolean inShadowPass() {
        return active != null && active.inShadowPass;
    }

    /** Whether a pack pipeline ran in the last frame. */
    public static boolean isActive() {
        return active != null;
    }

    @Nullable
    public static String describe() {
        PackPipeline pipeline = active;
        if (pipeline == null) {
            return null;
        }
        return pipeline.pack.name() + " [" + (pipeline.programs.folder().isEmpty() ? "root" : pipeline.programs.folder())
                + "] " + pipeline.compiled + " programs, " + pipeline.failed.size() + " failed";
    }

    public static int compiledPrograms() {
        return active == null ? 0 : active.compiled;
    }

    public static int failedPrograms() {
        return active == null ? 0 : active.failed.size();
    }

    private static void guarded(Runnable step) {
        RenderTarget main = Minecraft.getInstance().getMainRenderTarget();
        boolean wasRouting = routing;
        routing = false; // the pipeline's own state handling sees vanilla's shader
        try {
            RenderSystem.disableDepthTest();
            RenderSystem.depthMask(false);
            RenderSystem.disableBlend();
            RenderSystem.disableCull();
            GL11C.glDisable(GL11C.GL_STENCIL_TEST);
            step.run();
        } catch (RuntimeException e) {
            fail(active == null ? null : active.pack, e);
        } finally {
            restore(main);
            routing = wasRouting && active != null;
        }
        if (TerrainRenderer.CHECK_GL_ERRORS) {
            int error;
            while ((error = GL11C.glGetError()) != GL11C.GL_NO_ERROR) {
                if (glErrors++ < 5) {
                    LOGGER.error("GL error 0x{} in the shader pack pipeline", Integer.toHexString(error));
                }
            }
        }
    }

    private static void restore(RenderTarget main) {
        main.bindWrite(true);
        RenderSystem.enableDepthTest();
        RenderSystem.depthMask(true);
        RenderSystem.depthFunc(GL11C.GL_LEQUAL);
        RenderSystem.enableCull();
        RenderSystem.activeTexture(org.lwjgl.opengl.GL13C.GL_TEXTURE0);
        VertexBuffer.unbind();
        ShaderInstance shader = RenderSystem.getShader();
        if (shader != null) {
            shader.clear();
        } else {
            GL20C.glUseProgram(0);
        }
    }

    /** The pack is written for a newer OpenGL than this graphics card has, and does not run without it. */
    private static final class NeedsNewerGl extends RuntimeException {
        NeedsNewerGl(int glsl) {
            super("the pack needs OpenGL " + glsl / 100 + "." + glsl / 10 % 10);
        }
    }

    private static void fail(@Nullable ShaderPack pack, RuntimeException e) {
        if (drawingFar) { // the player's world goes on
            if (!farFailed) {
                LOGGER.error("Drawing a world behind a portal with its own shader pipeline failed; it gets the player's world's", e);
            }
            farFailed = true;
            routing = false;
            return;
        }
        LOGGER.error("Shader pack pipeline failed; the pack is off until it is loaded again", e);
        failedPack = pack;
        inFrame = false;
        routing = false;
        closeAll();
        net.minecraft.client.gui.components.toasts.SystemToast.addOrUpdate(Minecraft.getInstance().getToasts(),
                net.minecraft.client.gui.components.toasts.SystemToast.SystemToastId.PERIODIC_NOTIFICATION,
                net.minecraft.network.chat.Component.translatable("aetherion_core.toast.pack_failed.title"),
                net.minecraft.network.chat.Component.translatable(e instanceof NeedsNewerGl
                        ? "aetherion_core.toast.pack_needs_gl" : "aetherion_core.toast.pack_failed"));
    }

    /** The player left the world: a pack that failed gets another try in the next one. */
    public static void forgetFailure() {
        failedPack = null;
    }

    private static void closeAll() {
        if (active == null && FAR.isEmpty()) {
            return; // programs prepared by now are for a pack in Aetherion's own format
        }
        if (active != null) {
            active.close();
            active = null;
        }
        own = null;
        if (!FAR.isEmpty()) {
            FAR.forEach(FarPipeline::close);
            FAR.clear();
        }
        ProgramWarmup.clear();
    }
}
