package com.NiceMan9018.AetherionCore.aetherion_core.debug;

import com.NiceMan9018.AetherionCore.aetherion_core.AetherionConfig;
import com.NiceMan9018.AetherionCore.aetherion_core.shader.ShaderPackManager;
import javax.annotation.Nullable;
import com.NiceMan9018.AetherionCore.aetherion_core.Aetherion_core;
import com.NiceMan9018.AetherionCore.aetherion_core.api.event.SecondaryLevelEvent;
import com.NiceMan9018.AetherionCore.aetherion_core.api.viewport.ViewportHandle;
import com.NiceMan9018.AetherionCore.aetherion_core.world.ContextScope;
import com.NiceMan9018.AetherionCore.aetherion_core.world.RenderWorldContext;
import com.NiceMan9018.AetherionCore.aetherion_core.world.WorldContextManager;
import com.NiceMan9018.AetherionCore.aetherion_core.world.secondary.SecondaryLevelMarker;
import com.mojang.logging.LogUtils;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.chunk.LevelChunk;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.event.PlayLevelSoundEvent;
import net.neoforged.neoforge.event.level.ChunkEvent;
import net.neoforged.neoforge.event.level.LevelEvent;
import org.slf4j.Logger;

/**
 * Automated Phase 2 check, enabled with {@code -Daetherion.selftest=true} (the {@code clientSelfTest}
 * Gradle run). Once a world is loaded it opens a debug viewport into another dimension, waits for
 * chunks, verifies every isolation guarantee, closes the viewport, logs PASS/FAIL lines and quits.
 */
@EventBusSubscriber(modid = Aetherion_core.MODID, value = Dist.CLIENT)
public final class SelfTest {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final boolean ENABLED = Boolean.getBoolean("aetherion.selftest");
    private static final int RADIUS = 3;
    private static final int TIMEOUT_TICKS = 1200;

    private enum Stage { COMPARE, WAIT_FOR_WORLD, LOADING, TERRAIN, PORTAL, PACK, NATIVE, PARTICLES, MODS, BENCHMARK, ALLOC, SCENE, TERRAIN_MEMORY, PARTICLE_PROFILE, DUMP, DH, DH_BENCHMARK, DONE }

    private static Stage stage = Stage.WAIT_FOR_WORLD;
    private static int ticks;
    private static ViewportHandle handle;
    private static ResourceKey<Level> primaryDimension;
    private static ResourceKey<Level> target;
    private static TerrainSelfTest terrainTest;
    private static PortalSelfTest portalTest;
    private static PackSelfTest packTest;
    private static ModCompatSelfTest modsTest;
    private static ParticleSelfTest particleTest;
    /** {@code -Pbenchmark}: only the frame-time benchmark runs (TerrainBenchmark), no checks. */
    private static final boolean BENCHMARK = Boolean.getBoolean("aetherion.benchmark");
    private static TerrainBenchmark benchmark;
    /** {@code -PallocProfile[=<pack>]}: only the allocation profile runs (AllocationProfile, Phase 5.3). */
    @Nullable
    private static final String ALLOC_PROFILE = System.getProperty("aetherion.allocProfile");
    private static AllocationProfile allocProfile;
    /** {@code -PsceneProfile[=<pack>]}: only the scene profile runs (SceneProfile, Phase 7.1). */
    @Nullable
    private static final String SCENE_PROFILE = System.getProperty("aetherion.sceneProfile");
    private static SceneProfile sceneProfile;
    /** {@code -PterrainMemory=<pack>}: only compares terrain memory without and with the pack (TerrainMemoryProfile). */
    @Nullable
    private static final String TERRAIN_MEMORY = System.getProperty("aetherion.terrainMemory");
    private static TerrainMemoryProfile terrainMemory;
    /** {@code -PparticleProfile}: only the particle culling benchmark runs (ParticleProfile). */
    private static final boolean PARTICLE_PROFILE = Boolean.getBoolean("aetherion.particleProfile");
    private static ParticleProfile particleProfile;
    /** {@code -PframeDump=<pack>}: only saves consecutive frames of a few views (FrameDump, diagnosis). */
    @Nullable
    private static final String FRAME_DUMP = System.getProperty("aetherion.frameDump");
    private static FrameDump frameDump;
    /** {@code -PpackCompare=<pack>,<pack>}: only pictures and frame times of these packs (PackCompare). */
    @Nullable
    private static final String PACK_COMPARE = System.getProperty("aetherion.packCompare");
    private static PackCompare packCompare;
    /** {@code -PpackZoo=<pack>,<pack>}: only pictures of every block and mob under these packs (PackZoo). */
    @Nullable
    private static final String PACK_ZOO = System.getProperty("aetherion.packZoo");
    private static PackZoo packZoo;
    /** {@code -PblockTest=<mods>}: only whether each of their blocks still shows under shader packs (ModBlockTest). */
    private static final String BLOCK_TEST = System.getProperty("aetherion.blockTest");
    private static ModBlockTest blockTest;
    /** {@code -PnativeTest}: only the checks of packs in Aetherion's own format (NativePackSelfTest). */
    private static final boolean NATIVE_ONLY = System.getProperty("aetherion.nativeTest") != null;
    private static NativePackSelfTest nativeTest;
    /** {@code -PwithDh}: with Distant Horizons installed only its checks run (DhSelfTest). */
    private static DhSelfTest dhTest;
    /** {@code -PdhBenchmark}: only the frame times with Distant Horizons (DhBenchmark, DH.7). */
    private static final boolean DH_BENCHMARK = Boolean.getBoolean("aetherion.dhBenchmark");
    private static DhBenchmark dhBenchmark;
    /** The pack the player had selected: the run starts without it and puts the selection back at the end. */
    @Nullable
    private static String savedShaderPack;

    // Leak counters: events that must never mention a secondary level.
    private static int leakedLevelLoads;
    private static int leakedChunkLoads;
    private static int leakedSounds;
    // Events that must arrive for it instead.
    private static int secondaryLoads;
    private static int secondaryUnloads;
    private static int secondaryChunkLoads;

    private static final List<String> failures = new ArrayList<>();
    private static int checks;

    private SelfTest() {
    }

    // ------------------------------------------------------------------ listeners

    @SubscribeEvent
    public static void onLevelLoad(LevelEvent.Load event) {
        if (ENABLED && event.getLevel() instanceof ClientLevel level && SecondaryLevelMarker.isSecondary(level)) {
            leakedLevelLoads++;
        }
    }

    @SubscribeEvent
    public static void onChunkLoad(ChunkEvent.Load event) {
        if (ENABLED && event.getLevel() instanceof ClientLevel level && SecondaryLevelMarker.isSecondary(level)) {
            leakedChunkLoads++;
        }
    }

    @SubscribeEvent
    public static void onSound(PlayLevelSoundEvent event) {
        if (ENABLED && event.getLevel() instanceof ClientLevel level && SecondaryLevelMarker.isSecondary(level)) {
            leakedSounds++;
        }
    }

    @SubscribeEvent
    public static void onSecondaryLoad(SecondaryLevelEvent.Load event) {
        secondaryLoads++;
    }

    @SubscribeEvent
    public static void onSecondaryUnload(SecondaryLevelEvent.Unload event) {
        secondaryUnloads++;
    }

    @SubscribeEvent
    public static void onSecondaryChunk(SecondaryLevelEvent.ChunkLoad event) {
        secondaryChunkLoads++;
    }

    // ------------------------------------------------------------------ driver

    @SubscribeEvent
    public static void onTick(ClientTickEvent.Post event) {
        if (!ENABLED || stage == Stage.DONE) {
            return;
        }
        Minecraft minecraft = Minecraft.getInstance();
        try {
            switch (stage) {
                case WAIT_FOR_WORLD -> {
                    if (minecraft.level != null && minecraft.player != null && ++ticks >= 60) {
                        if (net.neoforged.fml.ModList.get().isLoaded(com.NiceMan9018.AetherionCore.aetherion_core.compat.dh.DhCompat.MODID)) {
                            clearWeather(minecraft);
                            startAtFixedSpot(minecraft);
                            withoutPlayersPack();
                            if (DH_BENCHMARK) {
                                dhBenchmark = new DhBenchmark();
                                stage = Stage.DH_BENCHMARK;
                            } else {
                                dhTest = new DhSelfTest(SelfTest::check);
                                stage = Stage.DH;
                            }
                        } else if (PACK_COMPARE != null) {
                            clearWeather(minecraft);
                            startAtFixedSpot(minecraft);
                            withoutPlayersPack();
                            packCompare = new PackCompare(PACK_COMPARE, minecraft);
                            stage = Stage.COMPARE;
                        } else if (BLOCK_TEST != null) {
                            clearWeather(minecraft);
                            startAtFixedSpot(minecraft);
                            withoutPlayersPack();
                            blockTest = new ModBlockTest(BLOCK_TEST, System.getProperty("aetherion.blockPacks", ""));
                            stage = Stage.COMPARE;
                        } else if (PACK_ZOO != null) {
                            clearWeather(minecraft);
                            startAtFixedSpot(minecraft);
                            withoutPlayersPack();
                            packZoo = new PackZoo(PACK_ZOO, System.getProperty("aetherion.packZooSet", "all"), minecraft);
                            stage = Stage.COMPARE;
                        } else if (NATIVE_ONLY) {
                            clearWeather(minecraft);
                            startAtFixedSpot(minecraft);
                            withoutPlayersPack();
                            nativeTest = new NativePackSelfTest(SelfTest::check);
                            stage = Stage.NATIVE;
                        } else if (FRAME_DUMP != null) {
                            clearWeather(minecraft);
                            startAtFixedSpot(minecraft);
                            withoutPlayersPack();
                            frameDump = new FrameDump(FRAME_DUMP);
                            stage = Stage.DUMP;
                        } else if (PARTICLE_PROFILE) {
                            clearWeather(minecraft);
                            startAtFixedSpot(minecraft);
                            withoutPlayersPack();
                            particleProfile = new ParticleProfile();
                            stage = Stage.PARTICLE_PROFILE;
                        } else if (TERRAIN_MEMORY != null) {
                            clearWeather(minecraft);
                            startAtFixedSpot(minecraft);
                            withoutPlayersPack();
                            terrainMemory = new TerrainMemoryProfile(TERRAIN_MEMORY);
                            stage = Stage.TERRAIN_MEMORY;
                        } else if (SCENE_PROFILE != null) {
                            clearWeather(minecraft);
                            startAtFixedSpot(minecraft);
                            withoutPlayersPack();
                            sceneProfile = new SceneProfile(SCENE_PROFILE);
                            stage = Stage.SCENE;
                        } else if (ALLOC_PROFILE != null) {
                            clearWeather(minecraft);
                            startAtFixedSpot(minecraft);
                            withoutPlayersPack();
                            allocProfile = new AllocationProfile(ALLOC_PROFILE);
                            stage = Stage.ALLOC;
                        } else if (BENCHMARK) {
                            clearWeather(minecraft);
                            startAtFixedSpot(minecraft);
                            withoutPlayersPack();
                            benchmark = new TerrainBenchmark();
                            stage = Stage.BENCHMARK;
                        } else {
                            start(minecraft);
                        }
                    }
                }
                case COMPARE -> {
                    if (blockTest != null ? blockTest.tick(minecraft)
                            : packZoo != null ? packZoo.tick(minecraft) : packCompare.tick(minecraft)) {
                        restorePlayersPack();
                        stage = Stage.DONE;
                        minecraft.stop();
                    }
                }
                case DUMP -> {
                    if (frameDump.tick(minecraft)) {
                        restorePlayersPack();
                        stage = Stage.DONE;
                        minecraft.stop();
                    }
                }
                case DH_BENCHMARK -> {
                    if (dhBenchmark.tick(minecraft)) {
                        restorePlayersPack();
                        stage = Stage.DONE;
                        minecraft.stop();
                    }
                }
                case DH -> {
                    if (dhTest.tick(minecraft)) {
                        finish(minecraft);
                    }
                }
                case PARTICLE_PROFILE -> {
                    if (particleProfile.tick(minecraft)) {
                        restorePlayersPack();
                        stage = Stage.DONE;
                        minecraft.stop();
                    }
                }
                case TERRAIN_MEMORY -> {
                    if (terrainMemory.tick(minecraft)) {
                        restorePlayersPack();
                        stage = Stage.DONE;
                        minecraft.stop();
                    }
                }
                case SCENE -> {
                    if (sceneProfile.tick(minecraft)) {
                        restorePlayersPack();
                        stage = Stage.DONE;
                        minecraft.stop();
                    }
                }
                case ALLOC -> {
                    if (allocProfile.tick(minecraft)) {
                        restorePlayersPack();
                        stage = Stage.DONE;
                        minecraft.stop();
                    }
                }
                case BENCHMARK -> {
                    if (benchmark.tick(minecraft)) {
                        restorePlayersPack();
                        stage = Stage.DONE;
                        minecraft.stop();
                    }
                }
                case LOADING -> {
                    RenderWorldContext context = secondary();
                    int loaded = context == null ? 0 : context.level().getChunkSource().getLoadedChunksCount();
                    int expected = (2 * RADIUS + 1) * (2 * RADIUS + 1);
                    if (++ticks > 40 && loaded >= expected && context.ingest().pendingCount() == 0) {
                        verify(minecraft, context, expected);
                    } else if (ticks > TIMEOUT_TICKS) {
                        fail("chunks loaded within " + TIMEOUT_TICKS + " ticks (got " + loaded + "/" + expected + ")");
                        finish(minecraft);
                    }
                }
                case TERRAIN -> {
                    if (terrainTest.tick(minecraft)) {
                        // Phase 4a: a secondary world drawn through a portal.
                        portalTest = new PortalSelfTest(SelfTest::check, target);
                        stage = Stage.PORTAL;
                    }
                }
                case PORTAL -> {
                    if (portalTest.tick(minecraft)) {
                        // Phase 4b.2: a shader pack's full-screen pipeline and the dimension flag.
                        packTest = new PackSelfTest(SelfTest::check, target);
                        stage = Stage.PACK;
                    }
                }
                case PACK -> {
                    if (packTest.tick(minecraft)) {
                        // Phase 4b.3 coverage over real packs, only with -PpacksDir=<folder>.
                        PackSelfTest.compileTestPacks(SelfTest::check, System.getProperty("aetherion.compileTestPacks", ""));
                        startAtFixedSpot(minecraft);
                        nativeTest = new NativePackSelfTest(SelfTest::check);
                        stage = Stage.NATIVE;
                    }
                }
                case NATIVE -> {
                    if (nativeTest.tick(minecraft)) {
                        if (NATIVE_ONLY) {
                            finish(minecraft);
                            return;
                        }
                        // Particle culling at the start spot, ticks frozen.
                        particleTest = new ParticleSelfTest(SelfTest::check, () -> startAtFixedSpot(minecraft));
                        stage = Stage.PARTICLES;
                    }
                }
                case PARTICLES -> {
                    if (particleTest.tick(minecraft)) {
                        if (ModCompatSelfTest.anyLoaded()) {
                            // Phase 5.2: other mods' blocks, only with -PwithMods.
                            modsTest = new ModCompatSelfTest(SelfTest::check);
                            stage = Stage.MODS;
                        } else {
                            finish(minecraft);
                        }
                    }
                }
                case MODS -> {
                    if (modsTest.tick(minecraft)) {
                        finish(minecraft);
                    }
                }
                default -> {
                }
            }
        } catch (RuntimeException e) {
            LOGGER.error("[Aetherion self-test] crashed", e);
            fail("no exception (" + e + ")");
            finish(minecraft);
        }
    }

    /**
     * Every run starts at the same spot and facing (Phase 5.2): the checks sample fixed screen
     * positions (the ground ahead, the river on the right), and the saved player position drifts
     * between runs. Feet on the surface at {@link #START_X}, {@link #START_Z} in the test world.
     */
    private static final double START_X = -130.5;
    private static final double START_Z = -55.9;
    private static final float START_YAW = 15.0F;

    private static void startAtFixedSpot(Minecraft minecraft) {
        net.minecraft.server.MinecraftServer server = minecraft.getSingleplayerServer();
        if (server == null || minecraft.player == null) {
            return;
        }
        java.util.UUID id = minecraft.player.getUUID();
        server.submit(() -> {
            net.minecraft.server.level.ServerPlayer player = server.getPlayerList().getPlayer(id);
            if (player == null) {
                return;
            }
            net.minecraft.server.level.ServerLevel level = player.serverLevel();
            int y = level.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING_NO_LEAVES,
                    net.minecraft.util.Mth.floor(START_X), net.minecraft.util.Mth.floor(START_Z));
            player.teleportTo(level, START_X, y, START_Z, START_YAW, 0.0F);
        }).join();
        minecraft.player.setYRot(START_YAW);
        minecraft.player.setXRot(0.0F);
    }

    /** Errors made on purpose are counted, each kind written out only a few times. */
    private static void driverMessages() {
        long before = com.NiceMan9018.AetherionCore.aetherion_core.compat.DriverMessages.errors();
        LOGGER.info("[Aetherion self-test] driver messages: {} errors before the test's own", before);
        if (!com.mojang.blaze3d.platform.GlDebug.isDebugEnabled()) {
            LOGGER.info("[Aetherion self-test] driver messages: not checked, the context reports none (KHR_debug)");
            return;
        }
        for (int i = 0; i < 1000; i++) {
            org.lwjgl.opengl.GL11C.glEnable(0x0BAD);
            org.lwjgl.opengl.GL11C.glGetError();
        }
        org.lwjgl.opengl.GL11C.glFinish();
        long counted = com.NiceMan9018.AetherionCore.aetherion_core.compat.DriverMessages.errors() - before;
        check("driver messages: " + counted + " of 1000 errors made on purpose counted", counted == 1000L);
    }

    /** The early part ran, and whatever it changed on the command line is back. Any other machine has its own reason not to. */
    private static void driverRecognition() {
        String status = com.NiceMan9018.AetherionCore.aetherion_core.compat.DriverProfile.status();
        check("driver recognition: " + status, !status.startsWith("failed") && !status.startsWith("early part"));
        if (status.equals("applied") || status.startsWith("hidden")) {
            long address = org.lwjgl.system.JNI.callP(org.lwjgl.system.APIUtil.apiCreateLibrary("kernel32").getFunctionAddress("GetCommandLineW"));
            String line = org.lwjgl.system.MemoryUtil.memUTF16(address);
            check("driver recognition: the command line is back (" + line.length() + " characters)", !line.startsWith("aetherion"));
            if (!status.equals("applied")) {
                return; // threaded submission is NVIDIA's
            }
            org.lwjgl.opengl.GLCapabilities gl = org.lwjgl.opengl.GL.getCapabilities();
            if (gl.GL_KHR_debug || gl.OpenGL43) {
                check("driver recognition: threaded submission is off",
                        org.lwjgl.opengl.GL11C.glIsEnabled(org.lwjgl.opengl.KHRDebug.GL_DEBUG_OUTPUT_SYNCHRONOUS));
            } else {
                LOGGER.info("[Aetherion self-test] driver recognition: threaded submission not checked, the context has no switch for it (KHR_debug)");
            }
        }
    }

    private static void start(Minecraft minecraft) {
        primaryDimension = minecraft.level.dimension();
        target = primaryDimension == Level.NETHER ? Level.OVERWORLD : Level.NETHER;
        LOGGER.info("[Aetherion self-test] primary {}, opening viewport into {}; player at {} facing {}", primaryDimension.location(),
                target.location(), minecraft.player.position(), minecraft.player.getYRot());

        clearWeather(minecraft);
        startAtFixedSpot(minecraft);
        withoutPlayersPack();
        driverRecognition();
        driverMessages();
        check("dormant before any viewport", WorldContextManager.get().isDormant());
        handle = DebugViewports.open(target, RADIUS);
        check("active after opening", !WorldContextManager.get().isDormant());
        stage = Stage.LOADING;
        ticks = 0;
    }

    /**
     * Rain changes frames between the stages' comparisons and draws in front of the test portal, so
     * the whole run keeps clear weather and no mobs near the spot (the test world is a throwaway dev world).
     */
    private static void clearWeather(Minecraft minecraft) {
        net.minecraft.server.MinecraftServer server = minecraft.getSingleplayerServer();
        if (server == null) {
            return;
        }
        server.execute(() -> {
            server.getGameRules().getRule(net.minecraft.world.level.GameRules.RULE_WEATHER_CYCLE).set(false, server);
            // Mobs that walk through a compared area between two frames fail image checks (a creeper at
            // night did, 2026-12-17): no spawning, and the mobs near the test spot are removed.
            server.getGameRules().getRule(net.minecraft.world.level.GameRules.RULE_DOMOBSPAWNING).set(false, server);
            for (net.minecraft.server.level.ServerLevel level : server.getAllLevels()) {
                level.setWeatherParameters(1_000_000, 0, false, false);
                net.minecraft.world.phys.AABB around = new net.minecraft.world.phys.AABB(START_X - 96, level.getMinBuildHeight(),
                        START_Z - 96, START_X + 96, level.getMaxBuildHeight(), START_Z + 96);
                level.getEntitiesOfClass(net.minecraft.world.entity.Mob.class, around, mob -> true).forEach(net.minecraft.world.entity.Entity::discard);
            }
        });
    }

    private static void verify(Minecraft minecraft, RenderWorldContext context, int expected) {
        ClientLevel secondary = context.level();
        ChunkPos focus = context.focus();

        check("primary world untouched", minecraft.level != secondary && minecraft.level.dimension() == primaryDimension);
        check("secondary is the target dimension", secondary.dimension() == target);
        check("secondary marked as secondary", SecondaryLevelMarker.isSecondary(secondary));
        check("primary not marked as secondary", !SecondaryLevelMarker.isSecondary(minecraft.level));
        check("chunks loaded >= " + expected, secondary.getChunkSource().getLoadedChunksCount() >= expected);

        LevelChunk center = secondary.getChunkSource().getChunk(focus.x, focus.z, false);
        check("focus chunk present", center != null);
        if (center != null) {
            int solid = 0;
            for (int y = secondary.getMinBuildHeight(); y < secondary.getMaxBuildHeight(); y += 2) {
                for (int i = 0; i < 16; i += 3) {
                    if (!center.getBlockState(new BlockPos(focus.getMinBlockX() + i, y, focus.getMinBlockZ() + i)).isAir()) {
                        solid++;
                    }
                }
            }
            check("focus chunk has blocks (" + solid + " sampled)", solid > 0);
        }

        boolean light = false;
        for (int sy = secondary.getMinSection(); sy < secondary.getMaxSection() && !light; sy++) {
            light = secondary.getLightEngine().getLayerListener(LightLayer.BLOCK).getDataLayerData(SectionPos.of(focus, sy)) != null
                    || secondary.getLightEngine().getLayerListener(LightLayer.SKY).getDataLayerData(SectionPos.of(focus, sy)) != null;
        }
        check("light data applied to secondary", light);
        check("dirty sections tracked (" + context.dirtySections().markedTotal() + ")", context.dirtySections().markedTotal() > 0);

        check("no LevelEvent.Load leaked (" + leakedLevelLoads + ")", leakedLevelLoads == 0);
        check("no ChunkEvent.Load leaked (" + leakedChunkLoads + ")", leakedChunkLoads == 0);
        check("SecondaryLevelEvent.Load fired once (" + secondaryLoads + ")", secondaryLoads == 1);
        check("SecondaryLevelEvent.ChunkLoad fired (" + secondaryChunkLoads + ")", secondaryChunkLoads >= expected);

        BlockPos probe = new BlockPos(focus.getMiddleBlockX(), 64, focus.getMiddleBlockZ());
        secondary.playSeededSound(null, probe.getX(), probe.getY(), probe.getZ(),
                BuiltInRegistries.SOUND_EVENT.wrapAsHolder(SoundEvents.STONE_BREAK), SoundSource.BLOCKS, 1.0F, 1.0F, 0L);
        secondary.playLocalSound(probe, SoundEvents.STONE_BREAK, SoundSource.BLOCKS, 1.0F, 1.0F, false);
        check("secondary sounds suppressed (" + leakedSounds + " leaked)", leakedSounds == 0);

        String own = minecraft.particleEngine.countParticles();
        long before = context.detachedRenderer().particles().spawned;
        long seen = context.detachedRenderer().particles().count();
        secondary.addParticle(ParticleTypes.FLAME, true, probe.getX(), probe.getY(), probe.getZ(), 0, 0, 0);
        context.detachedRenderer().particles().with(minecraft.particleEngine::tick);
        check("secondary particles kept in its own set (" + seen + " before, " + context.detachedRenderer().particles().count() + " after)",
                context.detachedRenderer().particles().spawned == before + 1 && context.detachedRenderer().particles().count() > 0
                        && minecraft.particleEngine.countParticles().equals(own));

        long kept = context.detachedRenderer().particles().count();
        secondary.levelEvent(net.minecraft.world.level.block.LevelEvent.PARTICLES_DESTROY_BLOCK, probe,
                net.minecraft.world.level.block.Block.getId(net.minecraft.world.level.block.Blocks.STONE.defaultBlockState()));
        secondary.levelEvent(net.minecraft.world.level.block.LevelEvent.PARTICLES_SPELL_POTION_SPLASH, probe, 0xFF0000);
        context.detachedRenderer().particles().with(minecraft.particleEngine::tick);
        check("secondary level events: particles in its own set (" + kept + " before, " + context.detachedRenderer().particles().count()
                        + " after), no sound (" + leakedSounds + ")", context.detachedRenderer().particles().count() >= kept + 60
                        && leakedSounds == 0 && minecraft.particleEngine.countParticles().equals(own));

        ClientLevel saved = minecraft.level;
        try (ContextScope ignored = ContextScope.enter(context)) {
            check("ContextScope swaps Minecraft.level", minecraft.level == secondary);
            check("ContextScope swaps block entity dispatcher", minecraft.getBlockEntityRenderDispatcher().level == secondary);
        }
        check("ContextScope restores Minecraft.level", minecraft.level == saved);

        check("world state captured from secondary", context.state().dimension == target);

        handle.close();
        check("dormant again after close", WorldContextManager.get().isDormant());
        check("SecondaryLevelEvent.Unload fired (" + secondaryUnloads + ")", secondaryUnloads == 1);
        check("primary still loaded", minecraft.level != null && minecraft.level.dimension() == primaryDimension);

        // Phase 3: Aetherion's terrain renderer on both backends, against vanilla.
        terrainTest = new TerrainSelfTest(SelfTest::check);
        stage = Stage.TERRAIN;
    }

    private static RenderWorldContext secondary() {
        for (RenderWorldContext context : WorldContextManager.get().secondaries()) {
            if (context.level().dimension() == target) {
                return context;
            }
        }
        return null;
    }

    private static void check(String name, boolean ok) {
        checks++;
        if (ok) {
            LOGGER.info("[Aetherion self-test] PASS {}", name);
        } else {
            fail(name);
        }
    }

    private static void fail(String name) {
        failures.add(name);
        LOGGER.error("[Aetherion self-test] FAIL {}", name);
    }

    /**
     * The checks compare frames against vanilla and load their own test packs, so the run starts
     * with no pack even when the player had one selected (it loads at startup).
     */
    private static void withoutPlayersPack() {
        String selected = AetherionConfig.shaderPack;
        if (selected != null && !selected.isEmpty()) {
            savedShaderPack = selected;
            LOGGER.info("[Aetherion self-test] turning off the selected shader pack {} for the run", selected);
            ShaderPackManager.disable();
        }
    }

    /** Puts the player's selection back into the config (loaded at the next start). */
    private static void restorePlayersPack() {
        if (savedShaderPack != null) {
            AetherionConfig.setShaderPack(savedShaderPack);
            savedShaderPack = null;
        }
    }

    private static void finish(Minecraft minecraft) {
        int binds = com.NiceMan9018.AetherionCore.aetherion_core.shader.pipeline.ProgramBindings.verifiedBinds;
        int stale = com.NiceMan9018.AetherionCore.aetherion_core.shader.pipeline.ProgramBindings.staleBinds;
        if (binds > 0) {
            check("shader pack textures are really bound, also after a pack was rebuilt (" + stale + " of " + binds
                    + " binds skipped for a deleted texture's id)", stale == 0);
        }
        restorePlayersPack();
        stage = Stage.DONE;
        if (handle != null && handle.isOpen()) {
            handle.close();
        }
        if (failures.isEmpty()) {
            LOGGER.info("[Aetherion self-test] RESULT: ALL {} CHECKS PASSED", checks);
        } else {
            LOGGER.error("[Aetherion self-test] RESULT: {} FAILED of {}: {}", failures.size(), checks, failures);
        }
        minecraft.stop();
    }
}
