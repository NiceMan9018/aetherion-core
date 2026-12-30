package com.NiceMan9018.AetherionCore.aetherion_core.debug;

import com.NiceMan9018.AetherionCore.aetherion_core.AetherionConfig;
import com.NiceMan9018.AetherionCore.aetherion_core.Aetherion_core;
import com.NiceMan9018.AetherionCore.aetherion_core.chunk.TerrainRenderer;
import com.NiceMan9018.AetherionCore.aetherion_core.shader.ShaderPackManager;
import com.mojang.logging.LogUtils;
import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import javax.annotation.Nullable;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RenderFrameEvent;
import org.slf4j.Logger;

/**
 * Phase 7.1: where a busy scene's frame time goes ({@code -PsceneProfile[=<pack>]}). A fixed scene is
 * built on a platform in the sky above the self-test spot: 40 chests, 40 signs with text, 10 banners,
 * 24 mobs (no AI), 12 armour stands with armour and 36 item frames on a wall. The camera is locked on
 * it at render distance 12, VSync off, unlimited FPS. Per path (vanilla, Aetherion, Aetherion with the
 * named pack; the Aetherion paths once without and once with 7.4b's uploads and quad writing): meshing finished, {@value #WARMUP_FRAMES} warm-up frames, {@value #MEASURED_FRAMES}
 * measured frames with CPU time, GPU time and draw calls per render stage ({@link StageProfiler}).
 * The scene is removed and the blocks put back at the end.
 */
@EventBusSubscriber(modid = Aetherion_core.MODID, value = Dist.CLIENT)
final class SceneProfile {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final String TAG = "aetherion_scene";
    private static final int RENDER_DISTANCE = 12;
    private static final int WARMUP_FRAMES = 200;
    private static final int MEASURED_FRAMES = 600;
    private static final int SETTLE_TIMEOUT_TICKS = 2400;
    private static final float PITCH = 12.0F;
    // The box the scene uses (forward, lateral, up from the platform's top).
    private static final int F_MIN = -3;
    private static final int F_MAX = 27;
    private static final int L_MAX = 13;
    private static final int UP = 6;

    /** {@code fast}: Phase 7.4b's streamed uploads and fast quad writing (off = as before 7.4b, for an A/B in one session). */
    /** {@code shadowCull}: Phase 9.2's shadow-pass culling for the camera's view (off = every section in the shadow camera's view). */
    private record Path(String name, boolean aetherion, @Nullable String pack, boolean fast, int scale, boolean shadowCull) {
        Path(String name, boolean aetherion, @Nullable String pack, boolean fast) {
            this(name, aetherion, pack, fast, 100, true);
        }
    }

    @Nullable
    private static Vec3 startPos;
    private static boolean savedInvulnerable;

    private enum Step { BUILD, WAIT_BUILD, CONFIGURE, WAIT_PACK, SETTLE, WARMUP, MEASURE, SAMPLE, NEXT }

    // Frame hooks (render thread).
    @Nullable
    private static Vec3 pinnedPos;
    private static float pinnedYaw;
    private static volatile long frames;
    private static volatile boolean measuring;

    private final List<Path> paths = new ArrayList<>();
    private final Map<String, List<StageProfiler.Row>> results = new LinkedHashMap<>();
    private final Map<String, Double> frameMs = new HashMap<>();
    private final Map<String, String> entityStats = new HashMap<>();
    private final Map<String, Map<String, List<String>>> objectRows = new LinkedHashMap<>();
    private final Map<String, List<String>> sampleRows = new LinkedHashMap<>();
    private static final int SAMPLED_FRAMES = 1500;
    private CpuSamples sampler;
    private int pathIndex;
    private Step step = Step.BUILD;
    private int ticks;
    private int idleTicks;
    private long framesAtStart;
    private long nanosAtStart;
    private long facesLeftOut;
    private long facesKept;

    // The blocks the scene replaced (server thread writes them once, before the scene is used).
    private final Map<BlockPos, BlockState> savedStates = new HashMap<>();
    private final Map<BlockPos, CompoundTag> savedBlockEntities = new HashMap<>();
    private volatile boolean built;

    private final boolean savedTerrain = AetherionConfig.terrainRenderer;
    private final boolean savedStreamed = AetherionConfig.streamedUploads;
    private final boolean savedFastQuads = AetherionConfig.fastQuadWriting;
    private final int savedRenderScale = AetherionConfig.shaderRenderScale;
    private int savedRenderDistance;
    private boolean savedVsync;
    private int savedFramerateLimit;
    private boolean savedHideGui;
    private boolean savedPause;

    /**
     * {@code -PsceneSight=wall|open}: sight line culling off and on, twice each, with more mobs, behind a wall that hides all
     * of it or in the open, where it can only cost. No method samples.
     */
    private static final String SIGHT = System.getProperty("aetherion.sceneSight", "");
    private final boolean savedSight = AetherionConfig.sightCulling;

    private static void setSight(Path path) {
        if (!SIGHT.isEmpty()) {
            AetherionConfig.sightCulling = path.name().startsWith("sight-on");
        }
    }

    /**
     * {@code -PsceneRoom=frames|paintings|signs|f3}: one room of the user's laptop test of 2026-12-30 (100 item frames of which 40
     * hold maps and 40 items, 30 paintings, or 30 signs, on a wall 13 blocks away), wall decoration culling off and on twice each.
     * {@code f3}: the frames, with the F3 screen closed and open instead.
     */
    private static final String ROOM = System.getProperty("aetherion.sceneRoom", "");
    private static final boolean SAVED_DECORATIONS = AetherionConfig.decorationCulling;

    private static void setRoom(Path path) {
        if (ROOM.isEmpty()) {
            return;
        }
        boolean on = path.name().startsWith("room-on");
        AetherionConfig.decorationCulling = AetherionConfig.mapAtlas = AetherionConfig.signTextCache = on || ROOM.equals("f3");
        if (ROOM.equals("f3")) {
            Minecraft minecraft = Minecraft.getInstance();
            minecraft.options.hideGui = false;
            if (minecraft.getDebugOverlay().showDebugScreen() != on) {
                minecraft.getDebugOverlay().toggleOverlay();
            }
        }
    }

    SceneProfile(String pack) {
        if (!ROOM.isEmpty()) {
            for (String name : new String[] {"room-off", "room-on", "room-off#2", "room-on#2"}) {
                paths.add(new Path(name, true, pack.isBlank() ? null : pack, true));
            }
            return;
        }
        if (!SIGHT.isEmpty()) {
            for (String name : new String[] {"sight-off", "sight-on", "sight-off#2", "sight-on#2"}) {
                paths.add(new Path(name, true, pack.isBlank() ? null : pack, true));
            }
            return;
        }
        paths.add(new Path("vanilla", false, null, false));
        paths.add(new Path("aetherion", true, null, true));
        if (!pack.isBlank()) {
            // Phase 9.1: shadow entities through vanilla's shared buffer vs a buffer per render type,
            // alternated twice in the same session so drift shows.
            paths.add(new Path("aetherion+pack-nocull", true, pack, true, 100, false));
            paths.add(new Path("aetherion+pack", true, pack, true, 100, true));
            paths.add(new Path("aetherion+pack-nocull#2", true, pack, true, 100, false));
            paths.add(new Path("aetherion+pack#2", true, pack, true, 100, true));
        }
    }

    @SubscribeEvent
    static void onFramePre(RenderFrameEvent.Pre event) {
        frames++;
        StageProfiler.frameStart();
        LocalPlayer player = Minecraft.getInstance().player;
        if (pinnedPos == null || player == null) {
            return;
        }
        player.setPos(pinnedPos);
        player.xo = player.xOld = pinnedPos.x;
        player.yo = player.yOld = pinnedPos.y;
        player.zo = player.zOld = pinnedPos.z;
        player.setDeltaMovement(Vec3.ZERO);
        player.setYRot(pinnedYaw);
        player.setXRot(PITCH);
        player.yRotO = pinnedYaw;
        player.xRotO = PITCH;
        player.setYHeadRot(pinnedYaw);
        player.yHeadRotO = pinnedYaw;
    }

    @SubscribeEvent
    static void onFramePost(RenderFrameEvent.Post event) {
        StageProfiler.frameEnd();
    }

    /** Advances by one client tick; returns true when finished. */
    boolean tick(Minecraft minecraft) {
        if (minecraft.player == null || minecraft.level == null) {
            return true;
        }
        if (minecraft.screen != null) {
            minecraft.setScreen(null);
        }
        ticks++;
        Path path = paths.get(Math.min(pathIndex, paths.size() - 1));
        switch (step) {
            case BUILD -> {
                if (minecraft.player.isDeadOrDying()) {
                    // A save left dead (an earlier profile's fall): respawn and start over.
                    minecraft.player.respawn();
                    ticks = 0;
                    return false;
                }
                if (ticks < 40) {
                    return false;
                }
                savedRenderDistance = minecraft.options.renderDistance().get();
                savedVsync = minecraft.options.enableVsync().get();
                savedFramerateLimit = minecraft.options.framerateLimit().get();
                savedHideGui = minecraft.options.hideGui;
                savedPause = minecraft.options.pauseOnLostFocus;
                minecraft.options.renderDistance().set(RENDER_DISTANCE);
                minecraft.options.enableVsync().set(false);
                minecraft.getWindow().updateVsync(false);
                minecraft.options.framerateLimit().set(260);
                minecraft.getWindow().setFramerateLimit(260);
                minecraft.options.hideGui = true;
                minecraft.options.pauseOnLostFocus = false;
                build(minecraft);
                next(Step.WAIT_BUILD);
            }
            case WAIT_BUILD -> {
                if (built && ticks >= 40) {
                    next(Step.CONFIGURE);
                } else if (ticks > 400) {
                    LOGGER.warn("[Aetherion scene] the scene was not built within 400 ticks");
                    restore(minecraft);
                    return true;
                }
            }
            case CONFIGURE -> {
                setSight(path);
                setRoom(path);
                AetherionConfig.terrainRenderer = path.aetherion();
                AetherionConfig.streamedUploads = path.fast();
                AetherionConfig.fastQuadWriting = path.fast();
                AetherionConfig.shaderRenderScale = path.scale();
                com.NiceMan9018.AetherionCore.aetherion_core.shader.pipeline.PackPipelines.shadowViewCulling = path.shadowCull();
                if (path.pack() != null) {
                    ShaderPackManager.select(path.pack(), message -> LOGGER.info("[Aetherion scene] {}", message));
                    next(Step.WAIT_PACK);
                } else {
                    minecraft.levelRenderer.allChanged();
                    next(Step.SETTLE);
                }
                LOGGER.info("[Aetherion scene] {}: meshing at render distance {}", path.name(), RENDER_DISTANCE);
            }
            case WAIT_PACK -> {
                if (ShaderPackManager.current() != null || com.NiceMan9018.AetherionCore.aetherion_core.nativepack.NativePacks.current() != null) {
                    next(Step.SETTLE);
                } else if (ticks > 600) {
                    LOGGER.warn("[Aetherion scene] {}: pack {} not loaded within 600 ticks", path.name(), path.pack());
                    next(Step.NEXT);
                }
            }
            case SETTLE -> {
                TerrainRenderer terrain = path.aetherion() ? TerrainRenderer.primary() : null;
                boolean idle = path.aetherion()
                        ? terrain != null && terrain.isIdle() && terrain.pendingBuilds() == 0 && terrain.stats.builtTotal > 0
                        : minecraft.levelRenderer.hasRenderedAllSections();
                idleTicks = idle ? idleTicks + 1 : 0;
                if (ticks >= 60 && idleTicks >= 40 || ticks > SETTLE_TIMEOUT_TICKS) {
                    // Again: selecting a pack saves the config file, and its reload resets every option from the file.
                    setSight(path);
                    setRoom(path);
                    AetherionConfig.terrainRenderer = path.aetherion();
                    AetherionConfig.streamedUploads = path.fast();
                    AetherionConfig.fastQuadWriting = path.fast();
                    AetherionConfig.shaderRenderScale = path.scale();
                    com.NiceMan9018.AetherionCore.aetherion_core.gpu.buffer.ImmediateUploads.streamedDraws = 0;
                    com.NiceMan9018.AetherionCore.aetherion_core.gpu.buffer.ImmediateUploads.fallbackDraws = 0;
                    framesAtStart = frames;
                    next(Step.WARMUP);
                }
            }
            case WARMUP -> {
                if (frames - framesAtStart >= WARMUP_FRAMES) {
                    StageProfiler.reset();
                    StageProfiler.enabled = true;
                    measuring = true;
                    framesAtStart = frames;
                    facesLeftOut = com.NiceMan9018.AetherionCore.aetherion_core.gpu.vertex.FastQuadWriter.facesLeftOut;
                    facesKept = com.NiceMan9018.AetherionCore.aetherion_core.gpu.vertex.FastQuadWriter.facesKept;
                    nanosAtStart = System.nanoTime();
                    next(Step.MEASURE);
                }
            }
            case MEASURE -> {
                long measured = frames - framesAtStart;
                if (measured >= MEASURED_FRAMES) {
                    long nanos = System.nanoTime() - nanosAtStart;
                    measuring = false;
                    StageProfiler.enabled = false;
                    results.put(path.name(), StageProfiler.rows());
                    objectRows.put(path.name(), StageProfiler.objectRows(SceneProfile::typeName));
                    frameMs.put(path.name(), nanos / 1.0e6 / measured);
                    entityStats.put(path.name(), minecraft.levelRenderer.getEntityStatistics());
                    LOGGER.info("[Aetherion scene] {}: {} frames, {} ms a frame ({})", path.name(), measured,
                            String.format(Locale.ROOT, "%.2f", nanos / 1.0e6 / measured), minecraft.levelRenderer.getEntityStatistics());
                    LOGGER.info("[Aetherion scene] {}: draws with per-vertex ids {}, of them out of their phase {}", path.name(),
                            com.NiceMan9018.AetherionCore.aetherion_core.shader.geometry.DrawIdRuns.drawsWithRuns,
                            com.NiceMan9018.AetherionCore.aetherion_core.shader.geometry.DrawIdRuns.drawsOutOfPhase);
                    LOGGER.info("[Aetherion scene] {}: streamed draws {}, fell back {}, ring {}", path.name(),
                            com.NiceMan9018.AetherionCore.aetherion_core.gpu.buffer.ImmediateUploads.streamedDraws,
                            com.NiceMan9018.AetherionCore.aetherion_core.gpu.buffer.ImmediateUploads.fallbackDraws,
                            com.NiceMan9018.AetherionCore.aetherion_core.gpu.buffer.ImmediateUploads.describe());
                    com.NiceMan9018.AetherionCore.aetherion_core.shader.pipeline.PackPipelines.describePasses()
                            .forEach(line -> LOGGER.info("[Aetherion scene] {}: pass {}", path.name(), line));
                    LOGGER.info("[Aetherion scene] {}: shadow pass entity draws {}, sections left out for the view {} (last frame)",
                            path.name(), com.NiceMan9018.AetherionCore.aetherion_core.shader.pipeline.PackPipelines.shadowEntityDraws(),
                            com.NiceMan9018.AetherionCore.aetherion_core.shader.pipeline.PackPipelines.shadowViewCulled());
                    if (!ROOM.isEmpty()) {
                        LOGGER.info("[Aetherion scene] {}: faces a frame: {} left out, {} kept", path.name(),
                                (com.NiceMan9018.AetherionCore.aetherion_core.gpu.vertex.FastQuadWriter.facesLeftOut - facesLeftOut) / measured,
                                (com.NiceMan9018.AetherionCore.aetherion_core.gpu.vertex.FastQuadWriter.facesKept - facesKept) / measured);
                    }
                    if (!SIGHT.isEmpty() && TerrainRenderer.primary() != null) {
                        LOGGER.info("[Aetherion scene] {} {}: behind walls {} entities, {} blocks", SIGHT, path.name(),
                                TerrainRenderer.primary().stats.entitiesBehindWalls, TerrainRenderer.primary().stats.blockEntitiesBehindWalls);
                    }
                    // What was measured, to compare the paths by eye (screenshots/scene-<path>.png).
                    net.minecraft.client.Screenshot.grab(minecraft.gameDirectory, "scene-" + path.name() + ".png",
                            minecraft.getMainRenderTarget(), message -> {
                            });
                    if (!SIGHT.isEmpty() || !ROOM.isEmpty() && path.name().endsWith("#2")) {
                        if (path.pack() != null) {
                            ShaderPackManager.disable();
                        }
                        next(Step.NEXT);
                        return false;
                    }
                    // Method samples in a separate window, so JFR's own cost is not in the timings above.
                    sampler = new CpuSamples();
                    sampler.start();
                    framesAtStart = frames;
                    next(Step.SAMPLE);
                }
            }
            case SAMPLE -> {
                if (frames - framesAtStart >= SAMPLED_FRAMES) {
                    sampleRows.put(path.name(), sampler.stop(minecraft.gameDirectory.toPath().resolve("benchmark")
                            .resolve("scene-" + path.name() + ".jfr"), 25));
                    if (path.pack() != null) {
                        ShaderPackManager.disable();
                    }
                    next(Step.NEXT);
                }
            }
            case NEXT -> {
                if (++pathIndex >= paths.size()) {
                    report(minecraft);
                    restore(minecraft);
                    return true;
                }
                next(Step.CONFIGURE);
            }
        }
        return false;
    }

    // ------------------------------------------------------------------ scene

    private void build(Minecraft minecraft) {
        MinecraftServer server = minecraft.getSingleplayerServer();
        if (server == null) {
            return;
        }
        java.util.UUID id = minecraft.player.getUUID();
        Direction forward = Direction.fromYRot(minecraft.player.getYRot());
        server.execute(() -> {
            ServerPlayer player = server.getPlayerList().getPlayer(id);
            if (player == null) {
                return;
            }
            ServerLevel level = player.serverLevel();
            BlockPos feet = player.blockPosition();
            startPos = player.position();
            // Lifted to the scene at y>=140 in survival: no fall or other damage while there or on the way back.
            savedInvulnerable = player.getAbilities().invulnerable;
            player.getAbilities().invulnerable = true;
            player.onUpdateAbilities();
            int ground = level.getHeight(Heightmap.Types.MOTION_BLOCKING, feet.getX(), feet.getZ());
            int y0 = Math.min(level.getMaxBuildHeight() - UP - 2, Math.max(ground + 30, 140));
            Scene scene = new Scene(level, new BlockPos(feet.getX(), y0, feet.getZ()), forward);
            scene.save(savedStates, savedBlockEntities);
            scene.build(server);
            float yaw = forward.toYRot();
            player.teleportTo(level, feet.getX() + 0.5, y0, feet.getZ() + 0.5, yaw, PITCH);
            pinnedPos = new Vec3(feet.getX() + 0.5, y0, feet.getZ() + 0.5);
            pinnedYaw = yaw;
            LOGGER.info("[Aetherion scene] built at {} facing {}: {}", scene.origin, forward, scene.census());
            built = true;
        });
    }

    /** The scene's layout, in the forward/lateral frame of the camera. */
    private static final class Scene {
        final ServerLevel level;
        final BlockPos origin;
        final Direction forward;
        final Direction right;
        final Direction facingCamera;

        Scene(ServerLevel level, BlockPos origin, Direction forward) {
            this.level = level;
            this.origin = origin;
            this.forward = forward;
            this.right = forward.getClockWise();
            this.facingCamera = forward.getOpposite();
        }

        BlockPos at(int f, int l, int up) {
            return origin.relative(forward, f).relative(right, l).above(up);
        }

        void save(Map<BlockPos, BlockState> states, Map<BlockPos, CompoundTag> blockEntities) {
            for (int f = F_MIN; f <= F_MAX; f++) {
                for (int l = -L_MAX; l <= L_MAX; l++) {
                    for (int up = -1; up <= UP; up++) {
                        BlockPos pos = at(f, l, up);
                        states.put(pos, level.getBlockState(pos));
                        BlockEntity be = level.getBlockEntity(pos);
                        if (be != null) {
                            blockEntities.put(pos, be.saveWithFullMetadata(level.registryAccess()));
                        }
                    }
                }
            }
        }

        void build(MinecraftServer server) {
            int flags = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE;
            for (int f = F_MIN; f <= F_MAX; f++) {
                for (int l = -L_MAX; l <= L_MAX; l++) {
                    level.setBlock(at(f, l, -1), Blocks.SMOOTH_STONE.defaultBlockState(), flags);
                    for (int up = 0; up <= UP; up++) {
                        level.setBlock(at(f, l, up), Blocks.AIR.defaultBlockState(), flags);
                    }
                }
            }
            if (!ROOM.isEmpty()) {
                buildRoom(server, flags);
                return;
            }
            CommandSourceStack source = server.createCommandSourceStack().withLevel(level).withPermission(4).withSuppressedOutput();
            String facing = facingCamera.getSerializedName();
            int rotation = facingCamera.get2DDataValue() * 4;
            String[] mobs = {"cow", "sheep", "pig", "villager", "iron_golem", "horse"};
            String[] items = {"diamond_sword", "apple", "compass", "bow", "golden_apple", "clock"};
            String[] colours = {"red", "blue", "green", "yellow", "purple"};
            float mobYaw = facingCamera.toYRot();
            for (int l = -10; l < 10; l++) {
                command(server, source, "setblock %s minecraft:chest[facing=%s]", at(5, l, 0), facing);
                command(server, source, "setblock %s minecraft:trapped_chest[facing=%s]", at(6, l, 0), facing);
                for (int row = 0; row < 2; row++) {
                    command(server, source, "setblock %s minecraft:oak_sign[rotation=%d]{front_text:{messages:['\"Aetherion\"','\"scene profile\"','\"sign %d\"','\"row %d\"']}}",
                            at(8 + row, l, 0), rotation, l + 10, row);
                }
            }
            for (int l = -10; l < 10; l += 2) {
                command(server, source, "setblock %s minecraft:white_banner[rotation=%d]{patterns:[{pattern:\"minecraft:stripe_top\",color:\"%s\"},{pattern:\"minecraft:cross\",color:\"black\"}]}",
                        at(11, l, 0), rotation, colours[(l + 10) / 2 % colours.length]);
            }
            int index = 0;
            for (int row = 0; row < (SIGHT.isEmpty() ? 2 : 8); row++) {
                for (int l = -11; l <= 11; l += 2) {
                    String mob = mobs[index++ % mobs.length];
                    command(server, source, "summon minecraft:%s %s {NoAI:1b,Silent:1b,PersistenceRequired:1b,Tags:[\"%s\"],Rotation:[%.1ff,0f]}",
                            mob, center(at(13 + (SIGHT.isEmpty() ? 2 * row : row), l, 0)), TAG, mobYaw);
                }
            }
            for (int l = -11; l <= 11; l += 2) {
                command(server, source, "summon minecraft:armor_stand %s {ShowArms:1b,Tags:[\"%s\"],Rotation:[%.1ff,0f],"
                                + "ArmorItems:[{id:\"minecraft:iron_boots\",count:1},{id:\"minecraft:iron_leggings\",count:1},"
                                + "{id:\"minecraft:diamond_chestplate\",count:1},{id:\"minecraft:golden_helmet\",count:1}],"
                                + "HandItems:[{id:\"minecraft:iron_sword\",count:1},{id:\"minecraft:shield\",count:1}]}",
                        center(at(18, l, 0)), TAG, mobYaw);
            }
            for (int l = -12; l <= 12; l++) {
                for (int up = 0; up <= 4; up++) {
                    level.setBlock(at(22, l, up), Blocks.STONE_BRICKS.defaultBlockState(), flags);
                }
            }
            if (SIGHT.equals("wall")) {
                for (int l = -L_MAX; l <= L_MAX; l++) {
                    for (int up = 0; up <= UP; up++) {
                        level.setBlock(at(2, l, up), Blocks.STONE.defaultBlockState(), flags);
                    }
                }
            }
            index = 0;
            for (int up = 1; up <= 3; up++) {
                for (int l = -11; l <= 11; l += 2) {
                    BlockPos pos = at(21, l, up);
                    command(server, source, "summon minecraft:item_frame %d %d %d {Facing:%db,Fixed:1b,Tags:[\"%s\"],Item:{id:\"minecraft:%s\",count:1}}",
                            pos.getX(), pos.getY(), pos.getZ(), facingCamera.get3DDataValue(), TAG, items[index++ % items.length]);
                }
            }
        }

        private void buildRoom(MinecraftServer server, int flags) {
            for (int l = -L_MAX; l <= L_MAX; l++) {
                for (int up = 0; up <= UP; up++) {
                    level.setBlock(at(14, l, up), Blocks.WHITE_CONCRETE.defaultBlockState(), flags);
                }
            }
            CommandSourceStack source = server.createCommandSourceStack().withLevel(level).withPermission(4).withSuppressedOutput();
            // Always noon, so that the pictures can be compared (put back in restore).
            command(server, source, "gamerule doDaylightCycle false");
            command(server, source, "time set 6000");
            command(server, source, "weather clear");
            if (ROOM.equals("signs")) {
                for (int i = 0; i < 30; i++) {
                    command(server, source, "setblock %s minecraft:oak_wall_sign[facing=%s]{front_text:{messages:['\"Sign %d\"','\"Aetherion\"','\"render test\"','\"line four\"']}}",
                            at(13, i % 10 - 5, 1 + i / 10), facingCamera.getSerializedName(), i);
                }
            } else if (ROOM.equals("paintings")) {
                String[] large = {"minecraft:match", "minecraft:bust", "minecraft:stage", "minecraft:void", "minecraft:skull_and_roses"};
                String[] small = {"minecraft:kebab", "minecraft:aztec", "minecraft:alban", "minecraft:bomb", "minecraft:plant"};
                for (int i = 0; i < 30; i++) {
                    boolean big = i % 2 == 0;
                    BlockPos pos = at(13, -12 + i % 10 / 2 * 5 + (big ? 0 : 2), i / 10 * 2);
                    command(server, source, "summon minecraft:painting %s {facing:%db,variant:\"%s\",Tags:[\"%s\"]}", pos,
                            facingCamera.get2DDataValue(), (big ? large : small)[i / 2 % 5], TAG);
                }
            } else {
                net.minecraft.world.item.Item[] items = {net.minecraft.world.item.Items.DIAMOND_SWORD, net.minecraft.world.item.Items.GOLDEN_APPLE,
                        net.minecraft.world.item.Items.EMERALD, net.minecraft.world.item.Items.BOW, net.minecraft.world.item.Items.STONE_PICKAXE};
                for (int i = 0; i < 100; i++) {
                    net.minecraft.world.entity.decoration.ItemFrame frame = new net.minecraft.world.entity.decoration.ItemFrame(level,
                            at(13, i % 20 - 10, i / 20), facingCamera);
                    frame.addTag(TAG);
                    if (i % 5 < 2) {
                        // The same ids every time: they are saved with the world.
                        net.minecraft.world.level.saveddata.maps.MapId id = new net.minecraft.world.level.saveddata.maps.MapId(9000 + i);
                        var map = net.minecraft.world.level.saveddata.maps.MapItemSavedData.createFresh(at(13, i % 20 - 10, 0).getX(), at(13, 0, 0).getZ(), (byte) 0, true, false, level.dimension());
                        for (int x = 0; x < 128; x++) {
                            for (int z = 0; z < 128; z++) {
                                map.setColor(x, z, (byte) (4 + ((x - 64) * (x - 64) + (z - 64) * (z - 64)) / (97 + i) % 200));
                            }
                        }
                        level.setMapData(id, map);
                        net.minecraft.world.item.ItemStack stack = new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.FILLED_MAP);
                        stack.set(net.minecraft.core.component.DataComponents.MAP_ID, id);
                        frame.setItem(stack, false);
                    } else if (i % 5 < 4) {
                        frame.setItem(new net.minecraft.world.item.ItemStack(items[i / 5 % items.length]), false);
                    }
                    level.addFreshEntity(frame);
                }
            }
        }

        private static String center(BlockPos pos) {
            return String.format(Locale.ROOT, "%.1f %d %.1f", pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5);
        }

        private static void command(MinecraftServer server, CommandSourceStack source, String format, Object... args) {
            Object[] converted = new Object[args.length];
            for (int i = 0; i < args.length; i++) {
                converted[i] = args[i] instanceof BlockPos pos ? pos.getX() + " " + pos.getY() + " " + pos.getZ() : args[i];
            }
            server.getCommands().performPrefixedCommand(source, String.format(Locale.ROOT, format, converted));
        }

        AABB box() {
            BlockPos a = at(F_MIN, -L_MAX, -1);
            BlockPos b = at(F_MAX, L_MAX, UP);
            return AABB.encapsulatingFullBlocks(a, b);
        }

        /** What was placed: block entities by type, entities by type (a failed command shows as a missing count). */
        String census() {
            Map<String, Integer> counts = new java.util.TreeMap<>();
            BlockPos a = at(F_MIN, -L_MAX, -1);
            BlockPos b = at(F_MAX, L_MAX, UP);
            for (BlockPos pos : BlockPos.betweenClosed(a, b)) {
                BlockEntity be = level.getBlockEntity(pos);
                if (be != null) {
                    counts.merge(net.minecraft.core.registries.BuiltInRegistries.BLOCK_ENTITY_TYPE.getKey(be.getType()).getPath(), 1, Integer::sum);
                }
            }
            for (Entity entity : level.getEntities((Entity) null, box(), e -> e.getTags().contains(TAG))) {
                counts.merge(net.minecraft.core.registries.BuiltInRegistries.ENTITY_TYPE.getKey(entity.getType()).getPath(), 1, Integer::sum);
            }
            return counts.toString();
        }
    }

    private void restore(Minecraft minecraft) {
        AetherionConfig.sightCulling = savedSight;
        AetherionConfig.decorationCulling = AetherionConfig.mapAtlas = AetherionConfig.signTextCache = SAVED_DECORATIONS;
        if (ROOM.equals("f3") && minecraft.getDebugOverlay().showDebugScreen()) {
            minecraft.getDebugOverlay().toggleOverlay();
        }
        pinnedPos = null;
        StageProfiler.enabled = false;
        AetherionConfig.terrainRenderer = savedTerrain;
        AetherionConfig.streamedUploads = savedStreamed;
        AetherionConfig.fastQuadWriting = savedFastQuads;
        AetherionConfig.setShaderRenderScale(savedRenderScale);
        com.NiceMan9018.AetherionCore.aetherion_core.shader.pipeline.PackPipelines.shadowViewCulling = true;
        minecraft.options.renderDistance().set(savedRenderDistance);
        minecraft.options.enableVsync().set(savedVsync);
        minecraft.options.framerateLimit().set(savedFramerateLimit);
        minecraft.options.hideGui = savedHideGui;
        minecraft.options.pauseOnLostFocus = savedPause;
        MinecraftServer server = minecraft.getSingleplayerServer();
        if (server != null && minecraft.player != null) {
            java.util.UUID id = minecraft.player.getUUID();
            server.submit(() -> {
                ServerPlayer player = server.getPlayerList().getPlayer(id);
                if (player == null) {
                    return;
                }
                ServerLevel level = player.serverLevel();
                if (startPos != null) {
                    player.teleportTo(level, startPos.x, startPos.y, startPos.z, player.getYRot(), player.getXRot());
                }
                player.fallDistance = 0.0F;
                if (!ROOM.isEmpty()) {
                    level.getGameRules().getRule(net.minecraft.world.level.GameRules.RULE_DAYLIGHT).set(true, server);
                }
                player.getAbilities().invulnerable = savedInvulnerable;
                player.onUpdateAbilities();
                int removed = 0;
                List<Entity> tagged = new ArrayList<>();
                level.getAllEntities().forEach(entity -> {
                    if (entity.getTags().contains(TAG)) {
                        tagged.add(entity);
                    }
                });
                for (Entity entity : tagged) {
                    entity.discard();
                    removed++;
                }
                int flags = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE;
                // Block entities first (so chests drop nothing), then everything else.
                savedStates.forEach((pos, state) -> level.removeBlockEntity(pos));
                savedStates.forEach((pos, state) -> level.setBlock(pos, state, flags));
                savedBlockEntities.forEach((pos, tag) -> {
                    BlockEntity be = level.getBlockEntity(pos);
                    if (be != null) {
                        be.loadWithComponents(tag, level.registryAccess());
                        be.setChanged();
                    }
                });
                for (ItemEntity item : level.getEntitiesOfClass(ItemEntity.class, new AABB(player.blockPosition()).inflate(40))) {
                    item.discard();
                }
                LOGGER.info("[Aetherion scene] removed {} entities and put back {} blocks", removed, savedStates.size());
            }).join();
        }
        minecraft.levelRenderer.allChanged();
    }

    private void report(Minecraft minecraft) {
        List<String> stages = new ArrayList<>();
        results.values().forEach(rows -> rows.forEach(row -> {
            if (!stages.contains(row.stage())) {
                stages.add(row.stage());
            }
        }));
        LOGGER.info("[Aetherion scene] RESULTS (locked view on the scene, render distance {}, VSync off, unlimited FPS, {} warm-up + {} measured frames):",
                RENDER_DISTANCE, WARMUP_FRAMES, MEASURED_FRAMES);
        StringBuilder header = new StringBuilder(String.format(Locale.ROOT, "%-18s", "stage (per frame)"));
        for (String path : results.keySet()) {
            header.append(String.format(Locale.ROOT, " | %-30s", path + ": CPU ms  GPU ms  draws"));
        }
        LOGGER.info("[Aetherion scene]   {}", header);
        StringBuilder csv = new StringBuilder("path,stage,cpu_ms,gpu_ms,draws\n");
        for (String stage : stages) {
            StringBuilder line = new StringBuilder(String.format(Locale.ROOT, "%-18s", stage));
            for (Map.Entry<String, List<StageProfiler.Row>> entry : results.entrySet()) {
                StageProfiler.Row row = entry.getValue().stream().filter(r -> r.stage().equals(stage)).findFirst().orElse(null);
                if (row == null) {
                    line.append(String.format(Locale.ROOT, " | %-30s", "-"));
                } else {
                    line.append(String.format(Locale.ROOT, " | %8.3f %7.3f %8.1f      ", row.cpuMs(), row.gpuMs(), row.draws()));
                    csv.append(String.format(Locale.ROOT, "%s,%s,%.4f,%.4f,%.2f%n", entry.getKey(), stage, row.cpuMs(), row.gpuMs(), row.draws()));
                }
            }
            LOGGER.info("[Aetherion scene]   {}", line);
        }
        StringBuilder total = new StringBuilder(String.format(Locale.ROOT, "%-18s", "frame (FPS)"));
        for (String path : results.keySet()) {
            double ms = frameMs.get(path);
            double draws = results.get(path).stream().mapToDouble(StageProfiler.Row::draws).sum();
            total.append(String.format(Locale.ROOT, " | %8.3f (%5.0f) %8.1f      ", ms, 1000.0 / ms, draws));
        }
        LOGGER.info("[Aetherion scene]   {}", total);
        entityStats.forEach((path, stats) -> LOGGER.info("[Aetherion scene]   {}: {}", path, stats));
        objectRows.forEach((path, byStage) -> byStage.forEach((stage, lines) -> {
            LOGGER.info("[Aetherion scene]   {} / {}: {}", path, stage, lines.get(0));
            lines.subList(1, lines.size()).forEach(line -> LOGGER.info("[Aetherion scene]       {}", line));
        }));
        sampleRows.forEach((path, lines) -> {
            LOGGER.info("[Aetherion scene]   {} method samples:", path);
            lines.forEach(line -> LOGGER.info("[Aetherion scene]     {}", line));
        });
        java.nio.file.Path out = minecraft.gameDirectory.toPath().resolve("benchmark").resolve("scene.csv");
        try {
            Files.createDirectories(out.getParent());
            Files.writeString(out, csv);
        } catch (IOException e) {
            LOGGER.warn("[Aetherion scene] could not write {}", out, e);
        }
    }

    private static String typeName(Object type) {
        if (type instanceof net.minecraft.world.entity.EntityType<?> entity) {
            return net.minecraft.core.registries.BuiltInRegistries.ENTITY_TYPE.getKey(entity).getPath();
        }
        if (type instanceof net.minecraft.world.level.block.entity.BlockEntityType<?> blockEntity) {
            var key = net.minecraft.core.registries.BuiltInRegistries.BLOCK_ENTITY_TYPE.getKey(blockEntity);
            return key == null ? "block entity" : key.getPath();
        }
        return String.valueOf(type);
    }

    private void next(Step next) {
        step = next;
        ticks = 0;
        idleTicks = 0;
    }
}
