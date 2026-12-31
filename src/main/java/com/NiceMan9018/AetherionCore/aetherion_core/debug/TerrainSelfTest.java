package com.NiceMan9018.AetherionCore.aetherion_core.debug;

import com.NiceMan9018.AetherionCore.aetherion_core.AetherionConfig;
import com.NiceMan9018.AetherionCore.aetherion_core.Aetherion_core;
import com.NiceMan9018.AetherionCore.aetherion_core.chunk.TerrainRenderer;
import com.NiceMan9018.AetherionCore.aetherion_core.core.GlCapabilities;
import com.NiceMan9018.AetherionCore.aetherion_core.gpu.draw.DrawMethod;
import com.mojang.logging.LogUtils;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.BiConsumer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.client.event.RenderFrameEvent;
import org.lwjgl.opengl.GL;
import org.slf4j.Logger;

/**
 * Phase 3 part of the self-test: renders the same view with the tier A backend, the tier B backend and
 * vanilla, checks the culling counters, measures FPS for each and saves a screenshot of each to
 * {@code run/screenshots/}. Settings are changed in memory only and restored afterwards.
 */
@EventBusSubscriber(modid = Aetherion_core.MODID, value = Dist.CLIENT)
final class TerrainSelfTest {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final int SETTLE_TIMEOUT_TICKS = 900;
    private static final int MIN_SETTLE_TICKS = 100;
    private static final long MEASURE_NANOS = 6_000_000_000L;

    private enum Mode { MODERN, COMPAT, VANILLA }

    private enum Step { SETUP, SETTLE, OCCLUSION_OFF, ENTITY_CULL, SIGHT, ROOM, LEAF_CULL, UPLOADS, TRANSLUCENT, OPTIONS, BLINDNESS, REBUILD, MEASURE, ROTATE, NEXT }

    private final BiConsumer<String, Boolean> check;
    private final List<Mode> modes = new ArrayList<>();
    private final List<String> results = new ArrayList<>();
    private int modeIndex;
    private Step step = Step.SETUP;
    private int ticks;
    private int idleTicks;
    private int reachableWithOcclusion;

    private static volatile boolean measuring;
    /** Camera pinned for the whole test so every mode renders the same view. */
    private static Vec3 pinnedPos;
    private static float pinnedYaw;
    private static float pinnedPitch;
    /** While set, the pinned camera turns 0.5 degrees per frame, so the view changes every frame. */
    private static volatile boolean rotating;
    private static volatile long frames;
    private static int rebuildDraws;
    private long measureStart;
    private float savedYaw;

    // Settings restored at the end.
    private final boolean savedTerrain = AetherionConfig.terrainRenderer;
    private final boolean savedCompat = AetherionConfig.forceCompatBackend;
    private final boolean savedOcclusion = AetherionConfig.occlusionCulling;
    private final boolean savedEntityCulling = AetherionConfig.entityCulling;
    private final boolean savedLeafCulling = AetherionConfig.leafCulling;
    // 7.4 culling checks: a pig in a section hidden by terrain, one in plain view, a leaf cube in the sky.
    private java.util.UUID hiddenPig;
    private java.util.UUID shownPig;
    private net.minecraft.core.SectionPos hiddenSection;
    private net.minecraft.core.SectionPos leafSection;
    private int leafQuadsCulled = -1;
    private UploadSelfTest uploadTest;
    private TranslucentSelfTest translucentTest;
    private OptionsScreenSelfTest optionsTest;
    private boolean savedPause;
    private boolean savedHideGui;

    TerrainSelfTest(BiConsumer<String, Boolean> check) {
        this.check = check;
        if (GL.getCapabilities().OpenGL45 && com.NiceMan9018.AetherionCore.aetherion_core.core.MappedMemory.works()) {
            modes.add(Mode.MODERN);
        }
        modes.add(Mode.COMPAT);
        modes.add(Mode.VANILLA);
    }

    @SubscribeEvent
    static void onFramePre(RenderFrameEvent.Pre event) {
        TerrainProfiler.begin(TerrainProfiler.Stage.FRAME);
        if (rotating) {
            pinnedYaw += 0.5F;
        }
        pin(Minecraft.getInstance().player);
    }

    private static void pin(LocalPlayer player) {
        if (pinnedPos == null || player == null) {
            return;
        }
        player.setPos(pinnedPos);
        player.xo = player.xOld = pinnedPos.x;
        player.yo = player.yOld = pinnedPos.y;
        player.zo = player.zOld = pinnedPos.z;
        player.setDeltaMovement(Vec3.ZERO);
        player.setYRot(pinnedYaw);
        player.setXRot(pinnedPitch);
        player.yRotO = pinnedYaw;
        player.xRotO = pinnedPitch;
        player.setYHeadRot(pinnedYaw);
        player.yHeadRotO = pinnedYaw;
    }

    @SubscribeEvent
    static void onFrame(RenderFrameEvent.Post event) {
        TerrainProfiler.end(TerrainProfiler.Stage.FRAME);
        TerrainProfiler.frameEnd();
        if (measuring) {
            frames++;
        }
    }

    /** Advances the test by one client tick; returns true when finished. */
    boolean tick(Minecraft minecraft) {
        if (minecraft.player == null || minecraft.level == null) {
            check.accept("world still loaded during terrain test", false);
            return true;
        }
        if (minecraft.screen != null && step != Step.OPTIONS) {
            minecraft.setScreen(null);
        }
        Mode mode = modes.get(modeIndex);
        pin(minecraft.player);
        ticks++;
        switch (step) {
            case SETUP -> {
                if (modeIndex == 0) {
                    savedPause = minecraft.options.pauseOnLostFocus;
                    savedHideGui = minecraft.options.hideGui;
                    minecraft.options.pauseOnLostFocus = false;
                    minecraft.options.hideGui = true;
                    pinnedPos = minecraft.player.position();
                    pinnedYaw = minecraft.player.getYRot();
                    pinnedPitch = 8.0F;
                }
                AetherionConfig.terrainRenderer = mode != Mode.VANILLA;
                // Only where there is a better one; the test of the settings screen saves what is set.
                AetherionConfig.forceCompatBackend = mode == Mode.COMPAT && modes.contains(Mode.MODERN);
                AetherionConfig.occlusionCulling = true;
                minecraft.levelRenderer.allChanged();
                LOGGER.info("[Aetherion self-test] terrain mode {}", mode);
                next(Step.SETTLE);
            }
            case SETTLE -> {
                boolean idle = mode == Mode.VANILLA
                        ? minecraft.levelRenderer.hasRenderedAllSections()
                        : TerrainRenderer.primary() != null && TerrainRenderer.primary().isIdle()
                                && TerrainRenderer.primary().pendingBuilds() == 0
                                && TerrainRenderer.primary().stats.builtTotal > 0;
                idleTicks = idle ? idleTicks + 1 : 0;
                if (ticks >= MIN_SETTLE_TICKS && idleTicks >= 20 || ticks > SETTLE_TIMEOUT_TICKS) {
                    if (mode != Mode.VANILLA) {
                        check.accept(mode + ": all visible sections built within " + SETTLE_TIMEOUT_TICKS + " ticks", idle);
                        verifyRenderer(minecraft, mode);
                        next(Step.OCCLUSION_OFF);
                    } else {
                        next(Step.MEASURE);
                    }
                }
            }
            case OCCLUSION_OFF -> {
                if (ticks == 1) {
                    reachableWithOcclusion = TerrainRenderer.primary().stats.reachable;
                    AetherionConfig.occlusionCulling = false;
                } else if (ticks == 5) {
                    int without = TerrainRenderer.primary().stats.reachable;
                    AetherionConfig.occlusionCulling = true;
                    check.accept(String.format(Locale.ROOT, "%s: occlusion culling never adds sections (%d with, %d without)",
                            mode, reachableWithOcclusion, without), reachableWithOcclusion <= without);
                    // Once, with the best backend there is: on a context below 4.5 that is COMPAT.
                    next(modeIndex == 0 ? Step.ENTITY_CULL : Step.TRANSLUCENT);
                }
            }
            case ENTITY_CULL -> {
                if (entityCulling(minecraft)) {
                    next(Step.SIGHT);
                }
            }
            case SIGHT -> {
                if (sightCulling(minecraft)) {
                    next(Step.ROOM);
                }
            }
            case ROOM -> {
                if (closedRoom(minecraft)) {
                    next(Step.LEAF_CULL);
                }
            }
            case LEAF_CULL -> {
                if (leafCulling(minecraft)) {
                    next(Step.UPLOADS);
                }
            }
            case UPLOADS -> {
                if (uploadTest == null) {
                    uploadTest = new UploadSelfTest(check);
                }
                if (uploadTest.tick(minecraft, ticks, pinnedPos, pinnedYaw)) {
                    uploadTest = null;
                    next(Step.TRANSLUCENT);
                }
            }
            case TRANSLUCENT -> {
                if (translucentTest == null) {
                    translucentTest = new TranslucentSelfTest(check, mode.toString());
                }
                if (translucentTest.tick(minecraft, ticks, pinnedPos, pinnedYaw, position -> pinnedPos = position)) {
                    translucentTest = null;
                    next(modeIndex == 0 ? Step.OPTIONS : Step.BLINDNESS);
                }
            }
            case OPTIONS -> {
                // 8.1: the Video Settings screen (once, in the first mode).
                if (optionsTest == null) {
                    optionsTest = new OptionsScreenSelfTest(check);
                }
                if (optionsTest.tick(minecraft, ticks)) {
                    optionsTest = null;
                    next(Step.BLINDNESS);
                }
            }
            case BLINDNESS -> {
                if (ticks == 1) {
                    // Blindness pulls the fog in to a few blocks, so almost everything is behind the fog.
                    minecraft.player.addEffect(new MobEffectInstance(MobEffects.BLINDNESS, 200));
                } else if (ticks == 30) {
                    TerrainRenderer.Stats stats = TerrainRenderer.primary().stats;
                    check.accept(String.format(Locale.ROOT, "%s: fog culling hides sections in blindness fog (%d culled, %d left visible)",
                            mode, stats.fogCulled, stats.visible), stats.fogCulled > 0 && stats.visible < stats.reachable);
                    minecraft.player.removeEffect(MobEffects.BLINDNESS);
                } else if (ticks == 60) {
                    next(Step.REBUILD);
                }
            }
            case REBUILD -> {
                // Another shader pack or setting rebuilds the terrain in place: the next frame must not be without it.
                if (ticks == 1) {
                    rebuildDraws = TerrainRenderer.primary().stats.commands;
                    TerrainRenderer.filledCommands = -1;
                    minecraft.levelRenderer.allChanged();
                } else if (ticks == 5) {
                    check.accept(String.format(Locale.ROOT, "%s: the first frame after a rebuild has its terrain (%d draws, %d before)",
                            mode, TerrainRenderer.filledCommands, rebuildDraws), TerrainRenderer.filledCommands >= rebuildDraws * 9 / 10);
                } else if (ticks == 60) {
                    next(Step.MEASURE);
                }
            }
            case MEASURE -> {
                if (ticks == 1) {
                    frames = 0;
                    measureStart = System.nanoTime();
                    measuring = true;
                    TerrainProfiler.enabled = true;
                    TerrainProfiler.reset();
                } else if (System.nanoTime() - measureStart >= MEASURE_NANOS) {
                    measuring = false;
                    TerrainProfiler.enabled = false;
                    LOGGER.info("[Aetherion self-test] {} profile {}", mode, TerrainProfiler.report());
                    double seconds = (System.nanoTime() - measureStart) / 1.0e9;
                    double fps = frames / seconds;
                    String shot = "aetherion_" + mode.name().toLowerCase(Locale.ROOT) + ".png";
                    Screenshot.grab(minecraft.gameDirectory, shot, minecraft.getMainRenderTarget(), message -> {
                    });
                    String line = String.format(Locale.ROOT, "%-7s still camera   %6.1f FPS  (%s)", mode, fps, minecraft.levelRenderer.getSectionStatistics());
                    results.add(line);
                    LOGGER.info("[Aetherion self-test] {}  screenshot {}", line, shot);
                    next(Step.ROTATE);
                }
            }
            case ROTATE -> {
                if (ticks == 1) {
                    savedYaw = pinnedYaw;
                    frames = 0;
                    measureStart = System.nanoTime();
                    rotating = true;
                    measuring = true;
                    TerrainProfiler.enabled = true;
                    TerrainProfiler.reset();
                } else if (System.nanoTime() - measureStart >= MEASURE_NANOS) {
                    measuring = false;
                    rotating = false;
                    TerrainProfiler.enabled = false;
                    pinnedYaw = savedYaw;
                    LOGGER.info("[Aetherion self-test] {} rotating profile {}", mode, TerrainProfiler.report());
                    double fps = frames / ((System.nanoTime() - measureStart) / 1.0e9);
                    results.add(String.format(Locale.ROOT, "%-7s turning camera %6.1f FPS", mode, fps));
                    next(Step.NEXT);
                }
            }
            case NEXT -> {
                if (++modeIndex >= modes.size()) {
                    restore(minecraft);
                    LOGGER.info("[Aetherion self-test] FPS comparison (same view, {} chunk render distance):",
                            minecraft.options.getEffectiveRenderDistance());
                    for (String line : results) {
                        LOGGER.info("[Aetherion self-test]   {}", line);
                    }
                    return true;
                }
                next(Step.SETUP);
            }
        }
        return false;
    }

    /**
     * Entity culling (7.4): a pig placed in a section the occlusion search did not reach (underground,
     * inside the view) is skipped by the entity loop; one on the ground ahead is not; with occlusion
     * culling off the hidden one is drawn again. Returns true when done.
     */
    private boolean entityCulling(Minecraft minecraft) {
        TerrainRenderer terrain = TerrainRenderer.primary();
        net.minecraft.server.MinecraftServer server = minecraft.getSingleplayerServer();
        if (ticks == 1) {
            hiddenSection = findHiddenSection(minecraft, terrain);
            check.accept("entity culling: a section in view hidden by terrain to place a pig in ("
                    + hiddenSection + ")", hiddenSection != null);
            if (hiddenSection == null || server == null) {
                return true;
            }
            double yaw = Math.toRadians(pinnedYaw);
            Vec3 ahead = pinnedPos.add(-Math.sin(yaw) * 6.0, 0.0, Math.cos(yaw) * 6.0);
            Vec3 hiddenAt = Vec3.atCenterOf(hiddenSection.center());
            net.minecraft.resources.ResourceKey<net.minecraft.world.level.Level> dimension = minecraft.level.dimension();
            server.submit(() -> {
                net.minecraft.server.level.ServerLevel level = server.getLevel(dimension);
                if (level == null) {
                    return;
                }
                int ground = level.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING_NO_LEAVES,
                        net.minecraft.util.Mth.floor(ahead.x), net.minecraft.util.Mth.floor(ahead.z));
                hiddenPig = spawnPig(level, hiddenAt.x, hiddenAt.y - 0.5, hiddenAt.z);
                shownPig = spawnPig(level, ahead.x, ground, ahead.z);
            }).join();
        } else if (ticks == 40) {
            net.minecraft.world.entity.Entity hidden = clientEntity(minecraft, hiddenPig);
            net.minecraft.world.entity.Entity shown = clientEntity(minecraft, shownPig);
            check.accept("entity culling: both test pigs reached the client", hidden != null && shown != null);
            check.accept(String.format(Locale.ROOT, "entity culling: pig behind terrain skipped, pig in view drawn (%d entities culled)",
                            terrain.stats.entitiesOccluded),
                    hidden != null && shown != null && terrain.occludedEntityIds.contains(hidden.getId())
                            && !terrain.occludedEntityIds.contains(shown.getId()));
            AetherionConfig.occlusionCulling = false;
        } else if (ticks == 50) {
            net.minecraft.world.entity.Entity hidden = clientEntity(minecraft, hiddenPig);
            check.accept("entity culling: without occlusion culling the hidden pig is drawn",
                    hidden != null && !terrain.occludedEntityIds.contains(hidden.getId()));
            AetherionConfig.occlusionCulling = true;
            if (server != null) {
                java.util.UUID a = hiddenPig, b = shownPig;
                server.execute(() -> server.getAllLevels().forEach(level -> {
                    for (java.util.UUID id : new java.util.UUID[] {a, b}) {
                        net.minecraft.world.entity.Entity pig = id == null ? null : level.getEntity(id);
                        if (pig != null) {
                            pig.discard();
                        }
                    }
                }));
            }
            return true;
        }
        return false;
    }

    private int reachableOutside;
    private int reachableInRoom;

    /**
     * The search from the camera's own space: in a closed stone room only the sections around the camera are reached; a hole
     * in its wall lets the search out again at once, and without the room it reaches what it did before. Returns true when done.
     */
    private boolean closedRoom(Minecraft minecraft) {
        TerrainRenderer terrain = TerrainRenderer.primary();
        net.minecraft.server.MinecraftServer server = minecraft.getSingleplayerServer();
        if (server == null) {
            return true;
        }
        net.minecraft.resources.ResourceKey<net.minecraft.world.level.Level> dimension = minecraft.level.dimension();
        net.minecraft.core.BlockPos feet = net.minecraft.core.BlockPos.containing(pinnedPos);
        if (ticks == 1) {
            reachableOutside = terrain.stats.reachable;
            sightBlocks.clear();
            server.submit(() -> {
                net.minecraft.server.level.ServerLevel level = server.getLevel(dimension);
                for (net.minecraft.core.BlockPos at : net.minecraft.core.BlockPos.betweenClosed(feet.offset(-3, -1, -3), feet.offset(3, 4, 3))) {
                    net.minecraft.core.BlockPos pos = at.immutable(), from = pos.subtract(feet);
                    boolean wall = Math.abs(from.getX()) == 3 || Math.abs(from.getZ()) == 3 || from.getY() == -1 || from.getY() == 4;
                    sightBlocks.put(pos, level.getBlockState(pos));
                    level.setBlock(pos, (wall ? net.minecraft.world.level.block.Blocks.STONE : net.minecraft.world.level.block.Blocks.AIR).defaultBlockState(), 18);
                }
            }).join();
        } else if (ticks == 40) {
            reachableInRoom = terrain.stats.reachable;
            TerrainRenderer.cameraSpace = false;
        } else if (ticks == 45) {
            check.accept(String.format(Locale.ROOT, "closed room: only the sections around the camera are reached (%d; %d outside, %d through the walls as before)",
                    reachableInRoom, reachableOutside, terrain.stats.reachable), reachableInRoom <= 27 && terrain.stats.reachable > reachableInRoom);
            TerrainRenderer.cameraSpace = true;
        } else if (ticks == 50) {
            check.accept("closed room: closed again with it on (" + terrain.stats.reachable + ")", terrain.stats.reachable <= 27);
            server.submit(() -> {
                server.getLevel(dimension).setBlock(feet.offset(3, 1, 0), net.minecraft.world.level.block.Blocks.GLASS.defaultBlockState(), 18);
                server.getLevel(dimension).setBlock(feet.offset(0, 4, 0), net.minecraft.world.level.block.Blocks.AIR.defaultBlockState(), 18);
            }).join();
        } else if (ticks == 70) {
            check.accept("closed room: a hole in the ceiling lets the search out (" + terrain.stats.reachable + ")", terrain.stats.reachable > 27);
            server.submit(() -> sightBlocks.forEach((pos, state) -> server.getLevel(dimension).setBlock(pos, state, 18))).join();
        } else if (ticks == 110) {
            int now = terrain.stats.reachable;
            check.accept("closed room: without it the search reaches what it did before (" + now + " of " + reachableOutside + ")",
                    Math.abs(now - reachableOutside) <= Math.max(20, reachableOutside / 50));
            return true;
        }
        return false;
    }

    private final java.util.Map<net.minecraft.core.BlockPos, net.minecraft.world.level.block.state.BlockState> sightBlocks = new java.util.LinkedHashMap<>();
    private int blocksHiddenByWall;

    /**
     * Sight lines: a wall a few blocks ahead hides the pig and the chest behind it, not the pig before it, though all are
     * in sections in view. Without the wall, or with the setting off, they are drawn. Returns true when done.
     */
    private boolean sightCulling(Minecraft minecraft) {
        TerrainRenderer terrain = TerrainRenderer.primary();
        net.minecraft.server.MinecraftServer server = minecraft.getSingleplayerServer();
        if (server == null) {
            return true;
        }
        net.minecraft.resources.ResourceKey<net.minecraft.world.level.Level> dimension = minecraft.level.dimension();
        double yaw = Math.toRadians(pinnedYaw);
        Vec3 ahead = new Vec3(-Math.sin(yaw), 0.0, Math.cos(yaw));
        Vec3 side = new Vec3(ahead.z, 0.0, -ahead.x);
        net.minecraft.core.BlockPos feet = net.minecraft.core.BlockPos.containing(pinnedPos);
        net.minecraft.world.entity.Entity hidden = clientEntity(minecraft, hiddenPig);
        net.minecraft.world.entity.Entity shown = clientEntity(minecraft, shownPig);
        if (ticks == 1) {
            sightBlocks.clear();
            server.submit(() -> {
                net.minecraft.server.level.ServerLevel level = server.getLevel(dimension);
                for (net.minecraft.core.BlockPos at : net.minecraft.core.BlockPos.betweenClosed(feet.offset(-16, -5, -16), feet.offset(16, 8, 16))) {
                    Vec3 from = Vec3.atCenterOf(at).subtract(pinnedPos);
                    double far = from.dot(ahead), across = Math.abs(from.dot(side));
                    boolean wall = far >= 4.0 && far < 5.6 && across < 10.0;
                    boolean room = far > 1.0 && far < 11.0 && across < 3.0 && at.getY() >= feet.getY() && at.getY() < feet.getY() + 4;
                    if (wall || room) {
                        net.minecraft.core.BlockPos pos = at.immutable();
                        sightBlocks.put(pos, level.getBlockState(pos));
                        level.setBlock(pos, (wall ? net.minecraft.world.level.block.Blocks.STONE : net.minecraft.world.level.block.Blocks.AIR).defaultBlockState(), 18);
                    }
                }
                net.minecraft.core.BlockPos chest = net.minecraft.core.BlockPos.containing(pinnedPos.add(ahead.scale(9.0)).add(side));
                level.setBlock(chest, net.minecraft.world.level.block.Blocks.CHEST.defaultBlockState(), 18);
                Vec3 behind = pinnedPos.add(ahead.scale(8.0)).subtract(side);
                Vec3 before = pinnedPos.add(ahead.scale(2.8));
                hiddenPig = spawnPig(level, behind.x, behind.y, behind.z);
                shownPig = spawnPig(level, before.x, before.y, before.z);
            }).join();
        } else if (ticks == 60) {
            check.accept("sight lines: both test pigs reached the client", hidden != null && shown != null);
            blocksHiddenByWall = terrain.stats.blockEntitiesBehindWalls;
            check.accept(String.format(Locale.ROOT, "sight lines: pig behind the wall skipped, pig before it drawn (%d entities, %d blocks behind walls)",
                            terrain.stats.entitiesBehindWalls, blocksHiddenByWall),
                    hidden != null && shown != null && terrain.behindWallsIds.contains(hidden.getId()) && !terrain.behindWallsIds.contains(shown.getId())
                            && !terrain.occludedEntityIds.contains(hidden.getId()));
            check.accept("sight lines: chest behind the wall skipped", blocksHiddenByWall >= 1);
            AetherionConfig.sightCulling = false;
        } else if (ticks == 65) {
            check.accept("sight lines: with the setting off nothing is skipped", terrain.stats.entitiesBehindWalls == 0 && terrain.stats.blockEntitiesBehindWalls == 0);
            AetherionConfig.sightCulling = true;
        } else if (ticks == 80) {
            check.accept("sight lines: skipped again with the setting on", hidden != null && terrain.behindWallsIds.contains(hidden.getId()));
            server.submit(() -> {
                net.minecraft.server.level.ServerLevel level = server.getLevel(dimension);
                sightBlocks.forEach((pos, state) -> {
                    if (level.getBlockState(pos).is(net.minecraft.world.level.block.Blocks.STONE)) {
                        level.setBlock(pos, net.minecraft.world.level.block.Blocks.AIR.defaultBlockState(), 18);
                    }
                });
            }).join();
        } else if (ticks == 110) {
            check.accept(String.format(Locale.ROOT, "sight lines: without the wall pig and chest are drawn (%d blocks behind walls, %d before)",
                            terrain.stats.blockEntitiesBehindWalls, blocksHiddenByWall),
                    hidden != null && !terrain.behindWallsIds.contains(hidden.getId()) && terrain.stats.blockEntitiesBehindWalls < blocksHiddenByWall);
            java.util.UUID a = hiddenPig, b = shownPig;
            server.submit(() -> {
                net.minecraft.server.level.ServerLevel level = server.getLevel(dimension);
                for (java.util.UUID id : new java.util.UUID[] {a, b}) {
                    net.minecraft.world.entity.Entity pig = id == null ? null : level.getEntity(id);
                    if (pig != null) {
                        pig.discard();
                    }
                }
                sightBlocks.forEach((pos, state) -> level.setBlock(pos, state, 18));
            }).join();
        } else if (ticks >= 140) {
            return true;
        }
        return false;
    }

    /** A built section along rays 15–30° below the view, 24–64 blocks out, that the occlusion search did not reach. */
    @javax.annotation.Nullable
    private net.minecraft.core.SectionPos findHiddenSection(Minecraft minecraft, TerrainRenderer terrain) {
        Vec3 eye = minecraft.player.getEyePosition();
        for (float down = 15.0F; down <= 30.0F; down += 5.0F) {
            for (float side = -10.0F; side <= 10.0F; side += 10.0F) {
                Vec3 direction = Vec3.directionFromRotation(down, pinnedYaw + side);
                for (int distance = 24; distance <= 64; distance += 4) {
                    Vec3 at = eye.add(direction.scale(distance));
                    net.minecraft.core.SectionPos pos = net.minecraft.core.SectionPos.of(at);
                    com.NiceMan9018.AetherionCore.aetherion_core.chunk.graph.RenderSection section =
                            terrain.section(pos.x(), pos.y(), pos.z());
                    if (section != null && section.built && !terrain.reached(section)) {
                        return pos;
                    }
                }
            }
        }
        return null;
    }

    private static java.util.UUID spawnPig(net.minecraft.server.level.ServerLevel level, double x, double y, double z) {
        net.minecraft.world.entity.animal.Pig pig = net.minecraft.world.entity.EntityType.PIG.create(level);
        if (pig == null) {
            return null;
        }
        pig.moveTo(x, y, z, 0.0F, 0.0F);
        pig.setNoAi(true);
        pig.setNoGravity(true);
        pig.setSilent(true);
        pig.setInvulnerable(true);
        level.addFreshEntity(pig);
        return pig.getUUID();
    }

    @javax.annotation.Nullable
    private static net.minecraft.world.entity.Entity clientEntity(Minecraft minecraft, java.util.UUID id) {
        if (id == null) {
            return null;
        }
        for (net.minecraft.world.entity.Entity entity : minecraft.level.entitiesForRendering()) {
            if (id.equals(entity.getUUID())) {
                return entity;
            }
        }
        return null;
    }

    /**
     * Leaf culling (7.4): a 5³ cube of persistent oak leaves in an empty sky section has 750 faces
     * without leaf culling and 600 with it (per axis direction, the four outer layers keep theirs).
     * Returns true when done.
     */
    private boolean leafCulling(Minecraft minecraft) {
        TerrainRenderer terrain = TerrainRenderer.primary();
        net.minecraft.server.MinecraftServer server = minecraft.getSingleplayerServer();
        if (ticks == 1) {
            leafSection = null;
            leafQuadsCulled = -1;
            if (server == null) {
                return true;
            }
            AetherionConfig.leafCulling = true;
            net.minecraft.core.SectionPos camera = net.minecraft.core.SectionPos.of(minecraft.player.position());
            net.minecraft.resources.ResourceKey<net.minecraft.world.level.Level> dimension = minecraft.level.dimension();
            leafSection = server.submit(() -> {
                net.minecraft.server.level.ServerLevel level = server.getLevel(dimension);
                for (int up = 2; level != null && up <= 6; up++) {
                    net.minecraft.core.SectionPos pos = camera.offset(0, up, 0);
                    if (pos.y() >= level.getMaxSection()) {
                        break;
                    }
                    net.minecraft.world.level.chunk.LevelChunkSection chunkSection =
                            level.getChunk(pos.x(), pos.z()).getSection(level.getSectionIndexFromSectionY(pos.y()));
                    if (chunkSection.hasOnlyAir()) {
                        net.minecraft.world.level.block.state.BlockState leaves = net.minecraft.world.level.block.Blocks.OAK_LEAVES
                                .defaultBlockState().setValue(net.minecraft.world.level.block.LeavesBlock.PERSISTENT, true);
                        forCube(pos, p -> level.setBlock(p, leaves, 3));
                        return pos;
                    }
                }
                return null;
            }).join();
            check.accept("leaf culling: an empty sky section for the leaf cube (" + leafSection + ")", leafSection != null);
            return leafSection == null;
        }
        com.NiceMan9018.AetherionCore.aetherion_core.chunk.graph.RenderSection section =
                terrain.section(leafSection.x(), leafSection.y(), leafSection.z());
        boolean ready = section != null && section.built && !section.dirty && terrain.pendingBuilds() == 0;
        if (leafQuadsCulled < 0 && ticks >= 30 && ready) {
            leafQuadsCulled = quads(section);
            AetherionConfig.leafCulling = false;
            terrain.markDirty(leafSection.x(), leafSection.y(), leafSection.z(), true);
            ticks = 1000;
        } else if (leafQuadsCulled >= 0 && ticks >= 1030 && ready) {
            int all = quads(section);
            AetherionConfig.leafCulling = savedLeafCulling;
            check.accept(String.format(Locale.ROOT, "leaf culling: buried leaf faces left out (%d quads with, %d without; 600 / 750 expected)",
                    leafQuadsCulled, all), leafQuadsCulled == 600 && all == 750);
            net.minecraft.core.SectionPos pos = leafSection;
            net.minecraft.resources.ResourceKey<net.minecraft.world.level.Level> dimension = minecraft.level.dimension();
            server.execute(() -> {
                net.minecraft.server.level.ServerLevel level = server.getLevel(dimension);
                if (level != null) {
                    forCube(pos, p -> level.setBlock(p, net.minecraft.world.level.block.Blocks.AIR.defaultBlockState(), 3));
                }
            });
            return true;
        } else if (ticks > 2400 || ticks > 600 && ticks < 1000) {
            check.accept("leaf culling: the leaf section was rebuilt in time", false);
            AetherionConfig.leafCulling = savedLeafCulling;
            return true;
        }
        return false;
    }

    private static void forCube(net.minecraft.core.SectionPos section, java.util.function.Consumer<net.minecraft.core.BlockPos> action) {
        for (int x = 5; x < 10; x++) {
            for (int y = 5; y < 10; y++) {
                for (int z = 5; z < 10; z++) {
                    action.accept(new net.minecraft.core.BlockPos(section.minBlockX() + x, section.minBlockY() + y, section.minBlockZ() + z));
                }
            }
        }
    }

    private static int quads(com.NiceMan9018.AetherionCore.aetherion_core.chunk.graph.RenderSection section) {
        int total = 0;
        for (int q : section.groupQuads) {
            total += q;
        }
        return total;
    }

    private void verifyRenderer(Minecraft minecraft, Mode mode) {
        TerrainRenderer terrain = TerrainRenderer.primary();
        check.accept(mode + ": Aetherion renderer active", terrain != null);
        if (terrain == null) {
            return;
        }
        TerrainRenderer.Stats s = terrain.stats;
        GlCapabilities.Tier expected = mode == Mode.MODERN ? GlCapabilities.Tier.MODERN : GlCapabilities.Tier.COMPAT;
        check.accept(mode + ": backend tier " + terrain.tier(), terrain.tier() == expected);
        if (mode == Mode.MODERN) {
            String asked = System.getProperty("aetherion.drawMethod", "");
            long indirect = DrawMethod.indirectDraws;
            check.accept(mode + ": draw method" + (asked.isEmpty() ? "" : " with '" + asked + "'") + " (" + indirect + " indirect, "
                    + DrawMethod.directDraws + " direct draws)", DrawMethod.direct() ? DrawMethod.directDraws > 0 && indirect <= 1
                    : asked.isEmpty() && indirect > 0);
        }
        check.accept(mode + ": sections visible (" + s.visible + " of " + s.known + ")", s.visible > 0);
        check.accept(mode + ": geometry uploaded (" + terrain.arenaUsedBytes() / 1024 + " KiB)", terrain.arenaUsedBytes() > 0);
        check.accept(mode + ": quads drawn (" + s.quadsDrawn + ")", s.quadsDrawn > 0);
        check.accept(mode + ": draws are batched per region (" + s.regionDraws + " calls for " + s.visible + " sections)",
                s.regionDraws > 0 && s.regionDraws < s.visible);
        check.accept(mode + ": frustum culling removes sections (" + s.frustumCulled + ")", s.frustumCulled > 0);
        check.accept(mode + ": face-group culling skips quads (" + s.quadsSkippedByFaceCulling + ")", s.quadsSkippedByFaceCulling > 0);
        check.accept(mode + ": player's section reported compiled", minecraft.levelRenderer.isSectionCompiled(minecraft.player.blockPosition()));
        check.accept(mode + ": no OpenGL errors (" + terrain.glErrors + ")", terrain.glErrors == 0);
    }

    private void next(Step next) {
        step = next;
        ticks = 0;
        idleTicks = 0;
    }

    private void restore(Minecraft minecraft) {
        AetherionConfig.terrainRenderer = savedTerrain;
        AetherionConfig.forceCompatBackend = savedCompat;
        AetherionConfig.occlusionCulling = savedOcclusion;
        AetherionConfig.entityCulling = savedEntityCulling;
        AetherionConfig.leafCulling = savedLeafCulling;
        if (uploadTest != null) {
            uploadTest.finish(minecraft);
            uploadTest = null;
        }
        if (translucentTest != null) {
            translucentTest.restore(minecraft);
            translucentTest = null;
        }
        if (optionsTest != null) {
            optionsTest.restore(minecraft);
            optionsTest = null;
        }
        minecraft.options.pauseOnLostFocus = savedPause;
        minecraft.options.hideGui = savedHideGui;
        pinnedPos = null;
        minecraft.levelRenderer.allChanged();
    }
}
