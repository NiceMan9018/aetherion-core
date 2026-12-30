package com.NiceMan9018.AetherionCore.aetherion_core.nativepack;

import com.NiceMan9018.AetherionCore.aetherion_core.chunk.FogParams;
import com.NiceMan9018.AetherionCore.aetherion_core.chunk.TerrainLayer;
import com.NiceMan9018.AetherionCore.aetherion_core.chunk.TerrainRenderer;
import com.NiceMan9018.AetherionCore.aetherion_core.core.GlCapabilities;
import com.NiceMan9018.AetherionCore.aetherion_core.debug.StageProfiler;
import com.NiceMan9018.AetherionCore.aetherion_core.gpu.draw.TerrainGpu;
import com.NiceMan9018.AetherionCore.aetherion_core.material.MaterialTable;
import com.NiceMan9018.AetherionCore.aetherion_core.material.PackIds;
import com.NiceMan9018.AetherionCore.aetherion_core.material.PackMaterials;
import com.NiceMan9018.AetherionCore.aetherion_core.portal.PortalOpening;
import com.NiceMan9018.AetherionCore.aetherion_core.shader.TerrainLighting;
import com.NiceMan9018.AetherionCore.aetherion_core.shader.geometry.RenderPhase;
import com.NiceMan9018.AetherionCore.aetherion_core.shader.pack.IdMappings;
import com.NiceMan9018.AetherionCore.aetherion_core.shader.pipeline.HandPass;
import com.NiceMan9018.AetherionCore.aetherion_core.shader.pipeline.PackPipelines;
import com.NiceMan9018.AetherionCore.aetherion_core.shader.uniform.UniformCapture;
import com.NiceMan9018.AetherionCore.aetherion_core.shader.uniform.UniformValues;
import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.VertexBuffer;
import com.mojang.logging.LogUtils;
import javax.annotation.Nullable;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.toasts.SystemToast;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.world.level.material.FogType;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Vector4f;
import org.lwjgl.opengl.GL11C;
import org.lwjgl.opengl.GL13C;
import org.lwjgl.opengl.GL20C;
import org.slf4j.Logger;

/**
 * Where the game's frame meets a pack in Aetherion's own format: the renderer's hooks call in here, and all of it
 * costs one field read while no such pack is on. A pack in the OptiFine format and one of these are never on
 * together. Render thread.
 */
public final class NativePacks {
    private static final Logger LOGGER = LogUtils.getLogger();

    @Nullable
    private static NativePack selected;
    @Nullable
    private static NativePack failed;
    @Nullable
    private static NativePipeline active;
    private static boolean inFrame;
    /** The world's draws go to the pack: {@code RenderSystem.getShader} asks {@link #shaderFor}. */
    public static boolean routing;
    /** For the self-test and the benchmark. */
    public static int framesRun;
    public static int farWorldsDrawn;
    public static int glErrors;

    private NativePacks() {
    }

    /** The chosen pack, also if it failed to run. */
    @Nullable
    public static NativePack current() {
        return selected;
    }

    /** Only {@code ShaderPackManager} calls this; it rebuilds the chunks too. */
    public static void select(@Nullable NativePack pack) {
        forgetMaterials();
        selected = pack;
        failed = null;
    }

    /** Whether this computer can run packs of this format: they need no more than Aetherion's terrain, OpenGL 3.3. */
    public static boolean supported() {
        return GlCapabilities.detect() != GlCapabilities.Tier.NONE;
    }

    /** A pack draws the world, or is about to. */
    public static boolean isActive() {
        return selected != null && selected != failed;
    }

    /** A pack draws the world right now, from the start of the level to its end. */
    public static boolean drawsWorlds() {
        return inFrame && active != null;
    }

    /** The pack draws this part of the game's picture itself ({@link PackManifest#SKY}, ...). */
    public static boolean replaces(String part) {
        return routing && selected != null && selected.manifest().replaces().contains(part);
    }

    /** The round shadows under mobs are not wanted: they have real ones. */
    public static boolean replacesEntityShadows() {
        return routing && active != null && active.hasShadows();
    }

    /** Whether the chunks as they are would do for that pack too: it is the same file, only another mode or other options. */
    public static boolean sameMeshes(@Nullable NativePack other) {
        return isActive() && other != null && NativePack.fileOf(selected.id()).equals(NativePack.fileOf(other.id()))
                && selected.manifest().materials().equals(other.manifest().materials());
    }

    /** The player left the world: a pack that failed gets another try in the next one. */
    public static void leaveWorld() {
        failed = null;
        if (active != null) {
            active.forgetWorlds();
        }
    }

    /** The chosen pack's materials, the same in every world: working them out takes too long for a walk through a portal. */
    @Nullable
    private static NativePack materialsOf;
    private static int[] materialIds = new int[0];
    private static byte[] materialLayers = new byte[0];
    /** Per entity type the number of the pack's name for it, 0 without one. */
    private static int[] mobIds = new int[0];

    /** Another pack, or the block tags have changed. */
    public static void forgetMaterials() {
        materialsOf = null;
    }

    /**
     * Sets up the meshes for the chosen pack: the ids of its materials, and light and shade kept apart.
     *
     * @return false without a pack in this format
     */
    public static boolean installMaterials() {
        NativePack pack = selected;
        if (pack == null || pack == failed) {
            return false;
        }
        if (materialsOf != pack) {
            PackMaterials.Result result = PackMaterials.build(pack.materials(message -> LOGGER.warn("[{}] {}", pack.id(), message)));
            materialIds = withEmission(result.table());
            materialLayers = result.layers();
            PackMaterials.OtherIds others = PackMaterials.buildOthers(new IdMappings(java.util.List.of(), java.util.List.of(), java.util.Map.of()),
                    pack.mobs(message -> LOGGER.warn("[{}] {}", pack.id(), message)));
            mobIds = others.entityTypes();
            for (int i = 0; i < mobIds.length; i++) {
                mobIds[i] = Math.max(mobIds[i], 0); // all without a name alike, so that a crowd stays one draw without ids
            }
            materialsOf = pack;
            LOGGER.info("{}: materials for {} block states ({} names not in this game)", pack.name(), result.mappedStates(), result.unknownNames());
        }
        MaterialTable.install(materialIds, materialLayers);
        PackIds.install(new int[0], mobIds, -1);
        TerrainLighting.set(false, 1.0F, true);
        return true;
    }

    /** Whether block tags the pack uses have changed since the meshes were set up. */
    public static boolean materialsChanged() {
        NativePack pack = selected;
        return pack != null && pack != failed && !MaterialTable.hasIds(withEmission(PackMaterials.build(pack.materials(message -> { })).table()));
    }

    /** Material id in the low byte, the block's own light in the next four bits, per block state. */
    private static int[] withEmission(int[] ids) {
        var states = net.minecraft.world.level.block.Block.BLOCK_STATE_REGISTRY;
        int[] table = new int[Math.max(ids.length, states.size())];
        for (var state : states) {
            int index = net.minecraft.world.level.block.Block.getId(state);
            int id = index < ids.length ? ids[index] : 0;
            if (index >= 0 && index < table.length) {
                table[index] = (id < 0 || id > PackManifest.MAX_MATERIALS ? 0 : id) | Math.min(15, state.getLightEmission()) << 8;
            }
        }
        return table;
    }

    // ---- the frame ------------------------------------------------------------------------------

    /** Start of the player's world, after the same call for packs in the OptiFine format. */
    public static void beginLevel(Minecraft minecraft, Camera camera, Matrix4f viewRotation, Matrix4f projection) {
        inFrame = false;
        routing = false;
        NativePack pack = selected;
        if (pack == null || pack == failed || minecraft.level == null) {
            closePipeline();
            return;
        }
        if (active == null || active.pack != pack) {
            closePipeline();
            try {
                long start = System.nanoTime();
                active = new NativePipeline(pack);
                LOGGER.info("{} is running, set up in {} ms", pack.name(), (System.nanoTime() - start) / 1_000_000);
                StageProfiler.follow(pack.name(), 2);
            } catch (RuntimeException e) {
                fail(pack, e);
                return;
            }
        }
        Vec3 eye = camera.getPosition();
        WorldView world = active.startFrame(minecraft.level, eye);
        world.values.beginFrame(viewRotation, projection, eye.x, eye.y, eye.z, minecraft.gameRenderer.getRenderDistance(), System.nanoTime());
        capture(world.values, minecraft.level, eye, camera, camera.getPartialTickTime());
        world.values.updateSmoothed();
        world.openings = Opening.around(minecraft.level, eye, world.values.sunPathRotation, camera.getPartialTickTime());
        guarded(() -> active.beginLevel(minecraft.getMainRenderTarget()));
        inFrame = active != null;
        routing = inFrame;
    }

    private static void capture(UniformValues values, ClientLevel level, Vec3 eye, Camera viewer, float partialTick) {
        UniformCapture.captureWorld(values, level, eye, partialTick);
        UniformCapture.captureViewer(values, Minecraft.getInstance(), viewer, partialTick);
        values.updateCelestial();
    }

    /** After the terrain renderer has set up its frame, before any terrain is drawn. */
    public static void renderShadows(TerrainRenderer terrain, Vec3 camera) {
        if (!inFrame || terrain.extendedVertices()) {
            return;
        }
        if (!active.behindPortal()) {
            UniformCapture.captureVanillaFog(active.homeValues());
        }
        float partialTick = Minecraft.getInstance().getTimer().getGameTimeDeltaPartialTick(false);
        guarded(() -> {
            routing = true; // mobs in the shadow maps are drawn by the game's renderers
            active.renderShadows(terrain, camera, partialTick);
        });
    }

    /** After everything solid and the worlds behind portals, before water, clouds and weather. */
    public static void afterOpaque(Minecraft minecraft) {
        if (!inFrame) {
            return;
        }
        drawHand(false);
        guarded(() -> active.light());
    }

    /** End of the world: its picture goes to the screen. */
    public static void endLevel(Minecraft minecraft) {
        if (!inFrame) {
            return;
        }
        drawHand(true);
        routing = false;
        inFrame = false;
        guarded(() -> active.finish());
        if (active != null) {
            framesRun++;
        }
    }

    // ---- worlds behind portals ------------------------------------------------------------------

    /**
     * A world behind a portal, as the portal shows it in this frame.
     *
     * @param camera    the player's camera carried through the portal
     * @param start     where one starts to see that world: the light there is what the light at the eye is otherwise
     * @param medium    what is there
     * @param modelView the camera's rotation in that world
     * @param distance  how far one sees there, in blocks
     * @param mark      what the portal's pixels have in the stencil; their depth is the portal's
     * @param opening   where on the screen they are
     * @param entry     the plane where that world begins, relative to {@code camera}, xyz pointing into it
     * @param portal    the portal's surface in the player's world, relative to the player's camera; null if the camera is through it
     */
    public record FarView(ClientLevel level, Vec3 camera, Vec3 start, FogType medium, Matrix4f modelView, Matrix4f projection,
                          FogParams fog, float distance, int mark, PortalOpening.Bounds opening, Vector4f entry, @Nullable Vector4f portal) {
    }

    /**
     * Draws a world behind a portal into the player's picture, as the pack draws the player's: with its own light, time,
     * sky, air and shadows. Between the player's solid things and water; {@link #afterPortals} follows the last one.
     */
    public static void drawFar(FarView far, Camera viewer, float partialTick, PackPipelines.FarPasses passes) {
        if (!drawsWorlds()) {
            return;
        }
        WorldView world = active.startFar(far.level, far.camera);
        UniformValues values = world.values;
        values.beginFrame(far.modelView, far.projection, far.camera.x, far.camera.y, far.camera.z, far.distance, System.nanoTime());
        values.followClock(active.homeValues());
        capture(values, far.level, far.camera, viewer, partialTick);
        values.isEyeInWater = switch (far.medium) {
            case WATER -> 1;
            case LAVA -> 2;
            case POWDER_SNOW -> 3;
            default -> 0;
        };
        BlockPos start = BlockPos.containing(far.start);
        int light = far.level.isLoaded(start) ? LevelRenderer.getLightColor(far.level, start) : LightTexture.FULL_BRIGHT;
        values.eyeBrightness.set(light & 0xFFFF, light >>> 16);
        values.fogColor.set(far.fog.color[0], far.fog.color[1], far.fog.color[2], far.fog.color[3]);
        values.fogStart = far.fog.start;
        values.fogEnd = far.fog.end;
        values.updateSmoothed();
        world.openings = Opening.into(far.level, far.camera, Minecraft.getInstance().level, values.sunPathRotation, partialTick);
        PortalOpening.Bounds opening = far.opening;
        world.show(far.mark, far.entry, opening.minX() * 0.5F + 0.5F, opening.minY() * 0.5F + 0.5F, opening.maxX() * 0.5F + 0.5F, opening.maxY() * 0.5F + 0.5F);
        if (far.portal != null) {
            active.addPortal(far.portal);
        }
        String outerStage = StageProfiler.currentStage();
        try {
            StageProfiler.stage("portal start");
            guarded(() -> active.enter(world));
            StageProfiler.stage("portal solid");
            farStep(passes::sky);
            farStep(passes::shadows);
            farStep(passes::opaque);
            guarded(() -> active.light());
            StageProfiler.stage("portal see-through");
            farStep(passes::translucent);
            guarded(() -> active.air());
            farWorldsDrawn++;
        } finally {
            guarded(() -> active.leave());
            if (outerStage != null) {
                StageProfiler.stage(outerStage);
            }
        }
    }

    /** What the game's renderers draw of it; nothing any more once the pack has failed. */
    private static void farStep(Runnable step) {
        if (active != null) {
            routing = true;
            try {
                step.run();
            } finally {
                routing = false;
            }
        }
    }

    /** After the last world behind a portal: solid things that follow stand in front of them. */
    public static void afterPortals() {
        if (drawsWorlds() && active.worldsBehindPortals() > 0) {
            guarded(() -> active.afterPortals());
        }
    }

    /** The projection as the pack's shaders use it in this frame: shifted by less than a pixel. */
    public static Matrix4f shifted(Matrix4f projection) {
        return drawsWorlds() ? active.shifted(projection) : projection;
    }

    private static void drawHand(boolean translucent) {
        NativePipeline pipeline = active;
        if (pipeline == null) {
            return;
        }
        boolean wasRouting = routing;
        pipeline.drawsHand(true);
        try {
            HandPass.draw(translucent, pipeline.homeValues().modelView, on -> routing = on || wasRouting && active != null);
        } catch (RuntimeException e) {
            fail(pipeline.pack, e);
        } finally {
            pipeline.drawsHand(false);
        }
    }

    // ---- draws ----------------------------------------------------------------------------------

    /** The pack's program for a shader of the game, or null to keep the game's. */
    @Nullable
    public static ShaderInstance shaderFor(ShaderInstance vanilla) {
        NativePipeline pipeline = active;
        if (pipeline == null || vanilla instanceof GeometryShader) {
            return null;
        }
        try {
            return pipeline.shaderFor(vanilla, RenderPhase.current());
        } catch (RuntimeException e) {
            fail(pipeline.pack, e);
            return null;
        }
    }

    /** Whether the pack wants to know which mob is drawn now. */
    public static boolean namesMobs() {
        return routing && active != null && active.namesMobs();
    }

    /** Whether this is a program of the pack that reads it. */
    public static boolean readsMobs(ShaderInstance shader) {
        return shader instanceof GeometryShader geometry && geometry.readsMobs;
    }

    /** The pack's program for the player's terrain, or null for Aetherion's own. */
    @Nullable
    public static TerrainGpu.CompactProgram terrainProgram(TerrainLayer layer) {
        NativePipeline pipeline = active;
        if (!routing || pipeline == null) {
            return null;
        }
        try {
            return pipeline.terrain(layer);
        } catch (RuntimeException e) {
            fail(pipeline.pack, e);
            return null;
        }
    }

    // ---- state ----------------------------------------------------------------------------------

    /**
     * The game is about to delete this depth buffer: no framebuffer of the pack may keep it alive.
     *
     * @return whether one had it
     */
    public static boolean letGoOfDepth(int depthTexture) {
        return active != null && active.letGoOfDepth(depthTexture);
    }

    /** Self-test. */
    public static boolean holdsDepth(int depthTexture) {
        return active != null && active.holdsDepth(depthTexture);
    }

    /** Runs a step with the game's state set aside, and puts back what the game expects. Nothing if the pack has failed. */
    private static void guarded(Runnable step) {
        if (active == null) {
            return;
        }
        RenderTarget main = Minecraft.getInstance().getMainRenderTarget();
        boolean wasRouting = routing;
        routing = false;
        try {
            RenderSystem.disableDepthTest();
            RenderSystem.depthMask(false);
            RenderSystem.disableBlend();
            RenderSystem.disableCull();
            GL11C.glDisable(GL11C.GL_STENCIL_TEST);
            step.run();
        } catch (RuntimeException e) {
            GL11C.glDisable(GL11C.GL_STENCIL_TEST);
            fail(active == null ? selected : active.pack, e);
        } finally {
            routing = false; // the clean-up is meant for the game's own shader
            main.bindWrite(true);
            RenderSystem.enableDepthTest();
            RenderSystem.depthMask(true);
            RenderSystem.depthFunc(GL11C.GL_LEQUAL);
            RenderSystem.enableCull();
            RenderSystem.activeTexture(GL13C.GL_TEXTURE0);
            VertexBuffer.unbind();
            ShaderInstance shader = RenderSystem.getShader();
            if (shader != null) {
                shader.clear();
            } else {
                GL20C.glUseProgram(0);
            }
            routing = wasRouting && active != null;
            if (active != null) {
                active.confineDraws();
            }
        }
        if (TerrainRenderer.CHECK_GL_ERRORS) {
            int error;
            while ((error = GL11C.glGetError()) != GL11C.GL_NO_ERROR) {
                if (glErrors++ < 5) {
                    LOGGER.error("GL error 0x{} in the pack's pipeline", Integer.toHexString(error));
                }
            }
        }
    }

    private static void fail(@Nullable NativePack pack, RuntimeException e) {
        LOGGER.error("{} failed; it is off until it is chosen again", pack == null ? "The shader pack" : pack.name(), e);
        failed = pack;
        inFrame = false;
        routing = false;
        closePipeline();
        Minecraft minecraft = Minecraft.getInstance();
        minecraft.tell(() -> { // after this frame: the chunks are lit for the pack
            if (minecraft.level != null) {
                minecraft.levelRenderer.allChanged();
            }
        });
        SystemToast.addOrUpdate(Minecraft.getInstance().getToasts(), SystemToast.SystemToastId.PERIODIC_NOTIFICATION,
                Component.translatable("aetherion_core.toast.pack_failed.title"), Component.translatable("aetherion_core.toast.pack_failed"));
    }

    private static void closePipeline() {
        if (active != null) {
            active.close();
            active = null;
        }
    }

    /** One line for F3, or null while no pack of this format runs. */
    @Nullable
    public static String describe() {
        return active == null ? null : active.describe();
    }

    /** Self-test: per target of the running pack, how many of its values are no numbers. */
    public static java.util.Map<String, Integer> invalidValues() {
        return active == null ? java.util.Map.of() : active.invalidValues();
    }

    /** Self-test: how many programs a draw had to wait for although all should have been made ahead, since the game started. */
    public static int programsMissed() {
        return NativePipeline.missed;
    }

    /** Self-test: how often each shadow map was drawn since the pack started. */
    @Nullable
    public static int[] drawnShadowMaps() {
        return active == null ? null : active.drawnShadowMaps();
    }
}
