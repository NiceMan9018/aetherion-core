package com.NiceMan9018.AetherionCore.aetherion_core.debug;

import com.NiceMan9018.AetherionCore.aetherion_core.Aetherion_core;
import com.NiceMan9018.AetherionCore.aetherion_core.chunk.TerrainRenderer;
import com.NiceMan9018.AetherionCore.aetherion_core.nativepack.NativePacks;
import com.NiceMan9018.AetherionCore.aetherion_core.shader.ShaderPackManager;
import com.NiceMan9018.AetherionCore.aetherion_core.shader.pipeline.PackPipelines;
import com.mojang.logging.LogUtils;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import javax.annotation.Nullable;
import net.minecraft.client.CameraType;
import net.minecraft.client.GraphicsStatus;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.FluidTags;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.entity.monster.Slime;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RenderFrameEvent;
import org.slf4j.Logger;

/**
 * Shader packs next to each other ({@code -PpackCompare=<pack>,<pack>,...}, {@code off} for none): the same places
 * at the same times of day with each, as pictures ({@code screenshots/compare-<scene>-<number of the pack>.png}) and
 * as frame times. Render distance 12, VSync off, the world held still.
 */
@EventBusSubscriber(modid = Aetherion_core.MODID, value = Dist.CLIENT)
final class PackCompare {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final int WARMUP_FRAMES = 150;
    private static final int MEASURED_FRAMES = 500;
    private static final int PROFILED_FRAMES = 200;

    /** What is special about a scene, beyond the place and the time of day. */
    private enum Setup {
        NONE, RAIN, MOBS, THIRD_PERSON, SHALLOWS, UNDER_WATER, LONG_DIVE, FOREST, NETHER, END,
        /** Fabulous graphics; {@code plain} is the same without. */
        FABULOUS,
        /** Cubes of many blocks on a platform in the air; the direction is not relative to where the player looks. */
        CHART,
        /** The far end of a hall in the air that is open to the north only: the sky's light from 14 down to 0 along its floor. */
        HALL,
        /** Dark and white walls in the air at {@link #HAZE_DISTANCES}, to the west, north and east; the direction is the world's. */
        HAZE,
        /** The landscape, in a direction of the world's. */
        LAND,
        /** The game has made its framebuffer again, as for another size of the window; {@code plain} is the same without. */
        REMADE,
        /** A portal right in front, with that world behind it. */
        PORTAL_NETHER, PORTAL_END, PORTAL_HOME,
        /** Steps per frame as at 60 frames a second, whatever the speed: right, forward (blocks) and turning (degrees). */
        TURNING(0.0, 0.0, 1.5F), WALKING(0.0, 0.09, 0.0F), ASIDE(0.09, 0.0, 0.0F), FLYING(0.0, 0.35, 0.0F),
        /** The mobs move, not the camera. */
        CROWD(0.08, 0.0, 0.0F);

        final double right;
        final double forward;
        final float turn;

        Setup() {
            this(0.0, 0.0, 0.0F);
        }

        Setup(double right, double forward, float turn) {
            this.right = right;
            this.forward = forward;
            this.turn = turn;
        }

        boolean moves() {
            return right != 0.0 || forward != 0.0 || turn != 0.0F;
        }

        boolean chart() {
            return this == CHART || this == HALL || this == HAZE;
        }

        @Nullable
        ResourceKey<Level> behindPortal() {
            return switch (this) {
                case PORTAL_NETHER -> Level.NETHER;
                case PORTAL_END -> Level.END;
                case PORTAL_HOME -> Level.OVERWORLD;
                default -> null;
            };
        }
    }

    /** Offsets from the self-test spot (or the one its setup finds) and its direction. */
    private record Scene(String name, double up, float yaw, float pitch, int time, Setup setup) {
        Scene(String name, double up, float yaw, float pitch, int time) {
            this(name, up, yaw, pitch, time, Setup.NONE);
        }
    }

    private static final List<Scene> VIEWS = List.of(
            new Scene("noon", 0, 0, 8, 6000),
            new Scene("behind", 0, 180, 5, 3500),
            new Scene("high", 28, 0, 22, 4000),
            new Scene("around", 28, 180, 18, 8000),
            new Scene("evening", 12, 90, 6, 12250),
            new Scene("night", 0, 0, 0, 18000));
    /** {@code -PpackCompareSet=things}: what is not landscape. */
    private static final List<Scene> THINGS = List.of(
            new Scene("mobs", 0, 180, 10, 4000, Setup.MOBS),
            new Scene("dark", 0, 180, 10, 18000, Setup.MOBS),
            new Scene("third", 0, 180, 12, 9500, Setup.THIRD_PERSON),
            new Scene("rain", 6, 0, 8, 6000, Setup.RAIN),
            new Scene("shallows", 0, 0, 48, 5000, Setup.SHALLOWS),
            new Scene("water", 0, 0, 0, 5000, Setup.UNDER_WATER),
            new Scene("window", 0, 0, -50, 5000, Setup.UNDER_WATER),
            new Scene("dive", 0, 0, 0, 5000, Setup.LONG_DIVE),
            new Scene("forest", 0, 90, -4, 11300, Setup.FOREST),
            new Scene("nether", 0, 0, 5, 6000, Setup.NETHER),
            new Scene("end", 0, 0, 20, 6000, Setup.END),
            new Scene("plain", 0, 0, 8, 6000),
            new Scene("remade", 0, 0, 8, 6000, Setup.REMADE),
            new Scene("fabulous", 0, 0, 8, 6000, Setup.FABULOUS),
            new Scene("portal", 0, 0, 8, 6000, Setup.PORTAL_NETHER),
            new Scene("toend", 0, 180, 8, 12250, Setup.PORTAL_END),
            new Scene("back", 0, 0, 5, 6000, Setup.PORTAL_HOME));
    /** {@code -PpackCompareSet=moves}: seen on the move ({@code moving-<scene>-<pack>.png}), then from the same place at rest. */
    private static final List<Scene> MOVES = List.of(
            new Scene("turn", 0, 180, 8, 4000, Setup.TURNING),
            new Scene("walk", 0, 180, 12, 4000, Setup.WALKING),
            new Scene("aside", 0, 0, 10, 9000, Setup.ASIDE),
            new Scene("fly", 14, 0, 15, 4000, Setup.FLYING),
            new Scene("crowd", 0, 180, 10, 4000, Setup.CROWD));
    /** {@code -PpackCompareSet=hours}: the light on all sides of cubes, seen to the north until noon and to the south after it. */
    private static final List<Scene> HOURS = Stream.concat(
            IntStream.of(500, 1500, 3000, 4500, 6000, 7500, 9000, 10500, 11500, 12500, 18000)
                    .mapToObj(time -> new Scene("h" + time, 30, time <= 6000 ? 180 : 0, 16, time, Setup.CHART)),
            IntStream.of(6000, 11500, 18000).mapToObj(time -> new Scene("hall" + time, 30, 180, 12, time, Setup.HALL))).toList();
    /** {@code -PpackCompareSet=haze}: how much the air hides, by distance, direction and time. */
    private static final List<Scene> HAZE = Stream.concat(
            Stream.of("w1000", "w6000", "w11000", "w12000", "w12700", "w13300", "w18000",
                            "n6000", "n11000", "n12000", "n12700", "n13300", "n18000", "e500", "e23300")
                    .map(name -> new Scene(name, 40, worldYaw(name.charAt(0)), 0, Integer.parseInt(name.substring(1)), Setup.HAZE)),
            Stream.of("lw12000", "lw12300", "lw12500", "lw13000", "ln12000", "le12000", "ls12000", "lw12700", "ln12700", "lw6000", "ln6000", "lw18000")
                    .map(name -> new Scene(name, 14, worldYaw(name.charAt(1)), 6, Integer.parseInt(name.substring(2)), Setup.LAND))).toList();
    private static final int[] HAZE_DISTANCES = {12, 24, 40, 56, 72, 90, 108, 126, 144};

    private static float worldYaw(char side) {
        return switch (side) {
            case 'w' -> 90.0F;
            case 'n' -> 180.0F;
            case 'e' -> 270.0F;
            default -> 0.0F;
        };
    }

    /** Three rows of seven, each as high as its number. Packs treat wool and concrete in ways of their own. */
    private static final List<Block> CUBES = List.of(
            Blocks.SNOW_BLOCK, Blocks.SAND, Blocks.STONE, Blocks.GRAVEL, Blocks.DIRT, Blocks.GRASS_BLOCK, Blocks.COBBLESTONE,
            Blocks.OAK_LOG, Blocks.BIRCH_LOG, Blocks.SPRUCE_LOG, Blocks.DARK_OAK_LOG, Blocks.OAK_PLANKS, Blocks.OAK_LEAVES, Blocks.BRICKS,
            Blocks.WHITE_WOOL, Blocks.BLUE_WOOL, Blocks.RED_WOOL, Blocks.QUARTZ_BLOCK, Blocks.LAPIS_BLOCK, Blocks.DIAMOND_BLOCK, Blocks.OBSIDIAN);
    /** Stripes on the ground from west to east, three blocks wide. */
    private static final List<Block> FLOOR = List.of(Blocks.SNOW_BLOCK, Blocks.SAND, Blocks.GRASS_BLOCK, Blocks.STONE,
            Blocks.LIGHT_GRAY_WOOL, Blocks.OAK_PLANKS, Blocks.DIRT, Blocks.GRAVEL, Blocks.COBBLESTONE);
    /** The set, or only the scenes named after it: {@code things:mobs:third}. {@code any:noon:mobs:h500} takes them from all sets. */
    private static final String[] SET = System.getProperty("aetherion.packCompareSet", "views").split(":");
    private static final List<Scene> SCENES = (SET[0].equals("things") ? THINGS : SET[0].equals("moves") ? MOVES
            : SET[0].equals("hours") ? HOURS : SET[0].equals("haze") ? HAZE : SET[0].equals("any") ? Stream.of(VIEWS, THINGS, MOVES, HOURS, HAZE).flatMap(List::stream).toList() : VIEWS).stream()
            .filter(scene -> SET.length == 1 || List.of(SET).contains(scene.name)).toList();
    private static final boolean SHORT = !SET[0].equals("views");
    private static final String TAG = "aetherion_compare";

    private enum Step { CHOOSE, LOAD, PLACE, MOVE, MEASURE, PROFILE }

    /** Frames until a moving camera arrives, and what it does until then. */
    private static int framesLeft;
    private static Setup motion = Setup.NONE;
    /** Where the mobs of a moving crowd end up. */
    private static final Map<Integer, Vec3> homes = new HashMap<>();
    /** The picture to take in the frame in which it arrives. */
    @Nullable
    private static String picture;

    @Nullable
    private static Vec3 place;
    private static float yaw;
    private static float pitch;
    private static long lastFrame;
    private static int skip;
    private static final long[] nanos = new long[MEASURED_FRAMES];
    private static volatile int measured = MEASURED_FRAMES;

    private final List<String> packs;
    private final List<String> rows = new ArrayList<>();
    private final Vec3 start;
    private final float startYaw;
    private int pack;
    private int scene;
    private int ticks;
    private int idle;
    private Step step = Step.CHOOSE;
    private int savedDistance;
    private final GraphicsStatus savedGraphics;
    private int from;
    /** The platform with the cubes, while it is there. Server thread. */
    private final List<BlockPos> chart = new ArrayList<>();
    @Nullable
    private Setup charted;

    PackCompare(String packs, Minecraft minecraft) {
        this.packs = List.of(packs.split(","));
        start = minecraft.player.position();
        startYaw = minecraft.player.getYRot();
        savedDistance = minecraft.options.renderDistance().get();
        savedGraphics = minecraft.options.graphicsMode().get();
        minecraft.options.renderDistance().set(12);
        minecraft.options.enableVsync().set(false);
        minecraft.getWindow().updateVsync(false);
        minecraft.options.framerateLimit().set(260); // unlimited
        minecraft.getWindow().setFramerateLimit(260);
        minecraft.options.hideGui = true;
        minecraft.options.pauseOnLostFocus = false;
        MinecraftServer server = minecraft.getSingleplayerServer();
        server.execute(() -> {
            server.getGameRules().getRule(GameRules.RULE_DAYLIGHT).set(false, server);
            server.getGameRules().getRule(GameRules.RULE_WEATHER_CYCLE).set(false, server);
            server.tickRateManager().setFrozen(true);
        });
        place = start;
        yaw = startYaw;
    }

    /** Holds the camera there, for {@link PackZoo}. */
    static void pin(Vec3 feet, float yaw, float pitch) {
        PackCompare.yaw = yaw;
        PackCompare.pitch = pitch;
        place = feet;
    }

    /** The time of day in every frame, or -1: the server's comes in once a second, between two ticks. */
    static long heldTime = -1L;

    static void release() {
        place = null;
        heldTime = -1L;
    }

    @SubscribeEvent
    static void onFramePre(RenderFrameEvent.Pre event) {
        LocalPlayer player = Minecraft.getInstance().player;
        if (place == null || player == null) {
            return;
        }
        if (heldTime >= 0L) {
            Minecraft.getInstance().level.setDayTime(heldTime);
        }
        if (motion == Setup.CROWD) {
            Vec3 forward = Vec3.directionFromRotation(0.0F, yaw);
            Vec3 step = new Vec3(-forward.z, 0.0, forward.x).scale(motion.right);
            for (Entity entity : Minecraft.getInstance().level.entitiesForRendering()) {
                if (entity instanceof LivingEntity && entity != player && entity.distanceToSqr(player) < 400.0) {
                    Vec3 home = homes.computeIfAbsent(entity.getId(), id -> entity.position());
                    Vec3 at = home.subtract(step.scale(framesLeft));
                    entity.setPos(at);
                    entity.xo = entity.xOld = at.x;
                    entity.yo = entity.yOld = at.y;
                    entity.zo = entity.zOld = at.z;
                }
            }
        }
        Setup motion = PackCompare.motion == Setup.CROWD ? Setup.NONE : PackCompare.motion;
        float yaw = PackCompare.yaw - motion.turn * framesLeft;
        Vec3 forward = Vec3.directionFromRotation(0.0F, yaw);
        Vec3 at = place.subtract(forward.scale(motion.forward * framesLeft)).subtract(new Vec3(-forward.z, 0.0, forward.x).scale(motion.right * framesLeft));
        player.setPos(at);
        player.xo = player.xOld = at.x;
        player.yo = player.yOld = at.y;
        player.zo = player.zOld = at.z;
        player.setDeltaMovement(Vec3.ZERO);
        player.setYRot(yaw);
        player.setXRot(pitch);
        player.yRotO = yaw;
        player.xRotO = pitch;
        player.setYHeadRot(yaw);
        player.yHeadRotO = yaw;
        long now = System.nanoTime();
        if (measured < MEASURED_FRAMES) {
            if (skip > 0) {
                skip--;
            } else {
                nanos[measured++] = now - lastFrame;
            }
        }
        lastFrame = now;
    }

    @SubscribeEvent
    static void onFramePost(RenderFrameEvent.Post event) {
        if (framesLeft > 0) {
            framesLeft--;
        } else if (picture != null) {
            Minecraft minecraft = Minecraft.getInstance();
            Screenshot.grab(minecraft.gameDirectory, picture, minecraft.getMainRenderTarget(), message -> { });
            picture = null;
        }
    }

    /** Advances by one client tick; returns true when finished. */
    boolean tick(Minecraft minecraft) {
        try {
            return advance(minecraft);
        } catch (RuntimeException e) {
            tidyUp(minecraft); // the world is kept for the next run
            throw e;
        }
    }

    private boolean advance(Minecraft minecraft) {
        if (minecraft.player == null || minecraft.level == null) {
            return true;
        }
        if (minecraft.screen != null) {
            minecraft.setScreen(null);
        }
        ticks++;
        String name = packs.get(pack);
        boolean none = name.equals("off");
        switch (step) {
            case CHOOSE -> {
                if (none) {
                    ShaderPackManager.disable();
                } else {
                    ShaderPackManager.select(name, message -> LOGGER.info("[Aetherion compare] {}", message));
                }
                next(Step.LOAD);
            }
            case LOAD -> {
                boolean running = none || name.equals(ShaderPackManager.currentName()) && (PackPipelines.isActive() || NativePacks.describe() != null);
                TerrainRenderer terrain = TerrainRenderer.primary();
                boolean ready = running && terrain != null && terrain.isIdle() && terrain.pendingBuilds() == 0 && terrain.stats.builtTotal > 0;
                idle = ready ? idle + 1 : 0;
                if (ticks > 60 && idle >= 30) {
                    LOGGER.info("[Aetherion compare] LOADED {}: {}", name, terrain.loadingReport());
                    scene = 0;
                    next(Step.PLACE);
                } else if (ticks > 1200) {
                    LOGGER.error("[Aetherion compare] FAIL {} did not start", name);
                    return next(minecraft);
                }
            }
            case PLACE -> {
                Scene at = SCENES.get(scene);
                if (ticks == 1) {
                    found = null;
                    place = null;
                    DebugViewports.close();
                    minecraft.options.hideGui = at.setup != Setup.MOBS && at.setup.behindPortal() == null;
                    homes.clear();
                    GraphicsStatus graphics = at.setup == Setup.FABULOUS ? GraphicsStatus.FABULOUS : savedGraphics;
                    if (minecraft.options.graphicsMode().get() != graphics) {
                        NativePackSelfTest.graphics(minecraft, graphics);
                    }
                    if (at.setup == Setup.REMADE) {
                        NativePackSelfTest.remakeFramebuffer(minecraft);
                    }
                    minecraft.options.setCameraType(at.setup == Setup.THIRD_PERSON ? CameraType.THIRD_PERSON_BACK : CameraType.FIRST_PERSON);
                    MinecraftServer server = minecraft.getSingleplayerServer();
                    UUID id = minecraft.player.getUUID();
                    server.execute(() -> found = arrange(server.getPlayerList().getPlayer(id), at));
                }
                if (found == null || !minecraft.level.dimension().equals(found.level)) {
                    ticks = Math.max(ticks, 2);
                    if (ticks > 400) {
                        LOGGER.error("[Aetherion compare] FAIL {} was not reached", at.name);
                        return next(minecraft);
                    }
                    return false;
                }
                if (place == null) {
                    place = found.position;
                    yaw = startYaw + found.yaw;
                    pitch = at.pitch;
                    ticks = 2;
                }
                minecraft.level.setDayTime(at.time);
                minecraft.level.setRainLevel(at.setup == Setup.RAIN ? 1.0F : 0.0F);
                boolean portal = at.setup.behindPortal() != null;
                if (portal && ticks == 10) { // the player stands there by now
                    DebugViewports.open(at.setup.behindPortal(), 8).glow(at.setup == Setup.PORTAL_END ? 0x38E0B8 : 0x9A3CFF);
                }
                TerrainRenderer terrain = TerrainRenderer.primary();
                idle = terrain != null && terrain.isIdle() && terrain.pendingBuilds() == 0 && (!portal || DebugViewports.ready()) ? idle + 1 : 0;
                if (ticks > (at.setup == Setup.LONG_DIVE ? 650 : SHORT && !at.setup.chart() ? 60 : 25) && idle >= 10 || ticks > 700) {
                    minecraft.level.setDayTime(at.time);
                    if (at.setup.moves()) {
                        motion = at.setup;
                        framesLeft = 60;
                        picture = "moving-" + at.name + "-" + pack + ".png";
                        next(Step.MOVE);
                    } else {
                        measure();
                    }
                }
            }
            case MOVE -> {
                if (picture == null) {
                    motion = Setup.NONE;
                    measure();
                }
            }
            case MEASURE -> {
                if (measured < MEASURED_FRAMES) {
                    return false;
                }
                long[] sorted = Arrays.copyOfRange(nanos, from, MEASURED_FRAMES);
                Arrays.sort(sorted);
                double average = Arrays.stream(sorted).average().orElse(0) / 1.0e6;
                rows.add(String.format(Locale.ROOT, "%-8s %-40s %7.1f FPS %6.2f ms, slowest 1%% %6.2f ms", SCENES.get(scene).name, name,
                        1000.0 / average, average, sorted[sorted.length * 99 / 100] / 1.0e6));
                LOGGER.info("[Aetherion compare] {}", rows.get(rows.size() - 1));
                Screenshot.grab(minecraft.gameDirectory, "compare-" + SCENES.get(scene).name + "-" + pack + ".png",
                        minecraft.getMainRenderTarget(), message -> { });
                StageProfiler.reset();
                StageProfiler.enabled = true;
                skip = 0;
                measured = MEASURED_FRAMES - PROFILED_FRAMES;
                next(Step.PROFILE);
            }
            case PROFILE -> {
                if (measured < MEASURED_FRAMES) {
                    return false;
                }
                StageProfiler.enabled = false;
                List<StageProfiler.Row> stages = StageProfiler.rows();
                profile("GPU", name, stages, StageProfiler.Row::gpuMs);
                profile("CPU", name, stages, StageProfiler.Row::cpuMs);
                TerrainRenderer drawn = TerrainRenderer.primary();
                LOGGER.info("[Aetherion compare] DRAWN {} {}: {} sections of terrain, {} draws", SCENES.get(scene).name, name,
                        drawn == null ? 0 : drawn.stats.visible, Math.round(stages.stream().mapToDouble(StageProfiler.Row::draws).sum()));
                if (++scene < SCENES.size()) {
                    next(Step.PLACE);
                } else {
                    if (NativePacks.describe() != null) {
                        LOGGER.info("[Aetherion compare] {}, GL errors {}", NativePacks.describe(), NativePacks.glErrors);
                    }
                    return next(minecraft);
                }
            }
        }
        return false;
    }

    private void measure() {
        skip = WARMUP_FRAMES;
        measured = SCENES.get(scene).setup.chart() ? MEASURED_FRAMES - 20 : SHORT ? MEASURED_FRAMES - 200 : 0;
        from = measured;
        next(Step.MEASURE);
    }

    private record Found(ResourceKey<Level> level, Vec3 position, float yaw) {
    }

    /** Set by the server's thread once a scene's place is ready. */
    @Nullable
    private volatile Found found;

    /** Server thread: puts the player where the scene is, and what belongs there around them. */
    private Found arrange(ServerPlayer player, Scene scene) {
        MinecraftServer server = player.server;
        List<Entity> placed = new ArrayList<>();
        for (ServerLevel level : server.getAllLevels()) {
            level.getEntities().getAll().forEach(entity -> {
                if (entity.getTags().contains(TAG)) {
                    placed.add(entity);
                }
            });
        }
        placed.forEach(Entity::discard);
        if (scene.setup != charted) {
            charted = scene.setup;
            chart.forEach(pos -> server.overworld().setBlock(pos, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS));
            chart.clear();
        }
        server.overworld().setDayTime(scene.time);
        ServerLevel level = server.overworld();
        Vec3 at = start.add(0.0, scene.up, 0.0);
        ItemStack held = ItemStack.EMPTY;
        float turned = scene.yaw;
        switch (scene.setup) {
            case MOBS, CROWD -> {
                held = shining(Items.DIAMOND_SWORD);
                List<EntityType<? extends LivingEntity>> types = List.of(EntityType.COW, EntityType.SHEEP, EntityType.CREEPER,
                        EntityType.ENDERMAN, EntityType.SLIME, EntityType.VILLAGER, EntityType.ARMOR_STAND, EntityType.BLAZE);
                Vec3 forward = Vec3.directionFromRotation(0.0F, startYaw + scene.yaw);
                Vec3 side = new Vec3(-forward.z, 0.0, forward.x);
                for (int i = 0; i < types.size(); i++) {
                    LivingEntity mob = types.get(i).create(level);
                    Vec3 spot = at.add(forward.scale(5.0 + i % 2 * 1.5)).add(side.scale((i - 3.5) * 1.3));
                    int y = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, Mth.floor(spot.x), Mth.floor(spot.z));
                    mob.moveTo(spot.x, y, spot.z, startYaw + scene.yaw + 150.0F, 0.0F);
                    mob.setYHeadRot(mob.getYRot());
                    mob.setYBodyRot(mob.getYRot());
                    if (mob instanceof Mob animal) {
                        animal.setNoAi(true);
                    }
                    if (mob instanceof Slime slime) {
                        slime.setSize(2, true);
                    }
                    if (mob instanceof ArmorStand) {
                        mob.setItemSlot(EquipmentSlot.CHEST, shining(Items.DIAMOND_CHESTPLATE));
                        mob.setItemSlot(EquipmentSlot.HEAD, new ItemStack(Items.GOLDEN_HELMET));
                    }
                    mob.addTag(TAG);
                    level.addFreshEntity(mob);
                }
            }
            case SHALLOWS -> {
                // Close above water one to three blocks deep, where the ground changes most often from block to block.
                Vec3 ahead = Vec3.directionFromRotation(0.0F, startYaw + scene.yaw).scale(3.0);
                int most = -1;
                for (int x = -96; x <= 96; x += 3) {
                    for (int z = -96; z <= 96; z += 3) {
                        int changes = shallows(level, Mth.floor(start.x) + x, Mth.floor(start.z) + z);
                        if (changes > most) {
                            most = changes;
                            at = new Vec3(Mth.floor(start.x) + x + 0.5 - ahead.x, level.getSeaLevel() + 0.6, Mth.floor(start.z) + z + 0.5 - ahead.z);
                        }
                    }
                }
            }
            case UNDER_WATER, LONG_DIVE -> {
                int deepest = 0;
                BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
                for (int x = -80; x <= 80; x += 4) {
                    for (int z = -80; z <= 80; z += 4) {
                        pos.set(start.x + x, level.getSeaLevel() - 1, start.z + z);
                        int depth = 0;
                        while (level.getFluidState(pos).is(FluidTags.WATER) && depth < 20) {
                            depth++;
                            pos.move(0, -1, 0);
                        }
                        if (depth > deepest) {
                            deepest = depth;
                            at = new Vec3(pos.getX() + 0.5, Math.min(pos.getY() + 2, level.getSeaLevel() - 3), pos.getZ() + 0.5);
                        }
                    }
                }
            }
            case FOREST -> {
                int most = 0;
                for (int x = -96; x <= 96; x += 6) {
                    for (int z = -96; z <= 96; z += 6) {
                        // On the ground, with trees towards the sun.
                        int leaves = 0;
                        for (int i = 0; i < 40; i++) {
                            int bx = Mth.floor(start.x) + x - 4 - i / 4 * 2;
                            int bz = Mth.floor(start.z) + z + (i % 4 - 2) * 2;
                            leaves += level.getHeight(Heightmap.Types.MOTION_BLOCKING, bx, bz) - level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, bx, bz) > 2 ? 1 : 0;
                        }
                        int gx = Mth.floor(start.x) + x;
                        int gz = Mth.floor(start.z) + z;
                        int y = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, gx, gz);
                        BlockPos ground = new BlockPos(gx, y - 1, gz);
                        if (leaves > most && level.getFluidState(ground).isEmpty() && level.getBlockState(ground).is(BlockTags.DIRT)) {
                            most = leaves;
                            at = new Vec3(gx + 0.5, y, gz + 0.5);
                        }
                    }
                }
                turned = 90.0F - startYaw; // west, where the sun goes down
            }
            case CHART -> {
                turned = scene.yaw - startYaw;
                BlockPos middle = BlockPos.containing(at);
                at = middle.getBottomCenter();
                for (int i = 0; i < 25 * 25; i++) {
                    put(level, middle.offset(i % 25 - 12, -1, i / 25 - 12), FLOOR.get(i % 25 / 3));
                }
                for (int i = 0; i < CUBES.size(); i++) {
                    int row = i / 7 + 1;
                    for (int height = 0; height < row; height++) {
                        put(level, middle.offset(i % 7 * 2 - 6, height, 2 + 3 * row), CUBES.get(i));
                        put(level, middle.offset(i % 7 * 2 - 6, height, -2 - 3 * row), CUBES.get(i));
                    }
                }
            }
            case HALL -> {
                turned = scene.yaw - startYaw;
                BlockPos middle = BlockPos.containing(at);
                at = middle.getBottomCenter();
                for (BlockPos pos : BlockPos.betweenClosed(middle.offset(-4, -1, -15), middle.offset(4, 5, 1))) {
                    boolean inside = Math.abs(pos.getX() - middle.getX()) < 4 && pos.getZ() <= middle.getZ() && pos.getY() >= middle.getY() && pos.getY() < middle.getY() + 5;
                    if (!inside) {
                        put(level, pos.immutable(), Blocks.STONE);
                    }
                }
            }
            case LAND -> turned = scene.yaw - startYaw;
            case HAZE -> {
                turned = scene.yaw - startYaw;
                BlockPos middle = BlockPos.containing(at);
                at = middle.getBottomCenter();
                Vec3 eye = at.add(0.0, player.getEyeHeight(), 0.0);
                for (float side : new float[] {90.0F, 180.0F, 270.0F}) {
                    for (int i = 0; i < HAZE_DISTANCES.length * 2; i++) {
                        // Eight degrees from one distance to the next, a dark wall and a white one for each.
                        Vec3 ahead = Vec3.directionFromRotation(0.0F, side + (i / 2 - 4) * 8.0F + (i % 2 == 0 ? -2.0F : 2.0F));
                        int distance = HAZE_DISTANCES[i / 2];
                        int half = Math.max(distance / 45, 0);
                        BlockPos wall = BlockPos.containing(eye.add(ahead.scale(distance)));
                        for (int a = -half; a <= half; a++) {
                            for (int b = -half; b <= half; b++) {
                                put(level, side == 180.0F ? wall.offset(a, b, 0) : wall.offset(0, b, a), i % 2 == 0 ? Blocks.COAL_BLOCK : Blocks.SNOW_BLOCK);
                            }
                        }
                    }
                }
            }
            case PORTAL_NETHER, PORTAL_END -> held = new ItemStack(Items.DIAMOND_SWORD);
            case NETHER, PORTAL_HOME -> {
                level = server.getLevel(Level.NETHER);
                at = open(level, new BlockPos((int) start.x / 8, 0, (int) start.z / 8));
            }
            case END -> {
                level = server.getLevel(Level.END);
                at = new Vec3(86.5, 90.0, 20.5);
                turned = (float) Math.toDegrees(Math.atan2(at.x, -at.z)) - startYaw; // towards the middle of the island
            }
            default -> {
            }
        }
        player.setItemInHand(InteractionHand.MAIN_HAND, held);
        player.teleportTo(level, at.x, at.y, at.z, startYaw + turned, scene.pitch);
        return new Found(level.dimension(), at, turned);
    }

    private void put(ServerLevel level, BlockPos pos, Block block) {
        if (level.getBlockState(pos).isAir() && level.setBlock(pos, block.defaultBlockState(), Block.UPDATE_CLIENTS)) {
            chart.add(pos);
        }
    }

    private static ItemStack shining(Item item) {
        ItemStack stack = new ItemStack(item);
        stack.set(DataComponents.ENCHANTMENT_GLINT_OVERRIDE, true);
        return stack;
    }

    /** How often the ground changes around here, all of it under shallow water and open sky; -1: it is not. */
    private static int shallows(ServerLevel level, int x, int z) {
        BlockState[][] ground = new BlockState[7][7];
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        for (int i = 0; i < 7; i++) {
            for (int j = 0; j < 7; j++) {
                pos.set(x + i - 3, level.getSeaLevel() - 1, z + j - 3);
                if (level.getHeight(Heightmap.Types.MOTION_BLOCKING, pos.getX(), pos.getZ()) != level.getSeaLevel()) {
                    return -1;
                }
                int depth = 0;
                while (level.getFluidState(pos).is(FluidTags.WATER) && depth < 4) {
                    depth++;
                    pos.move(0, -1, 0);
                }
                if (depth < 1 || depth > 3) {
                    return -1;
                }
                ground[i][j] = level.getBlockState(pos);
            }
        }
        int changes = 0;
        for (int i = 0; i < 6; i++) {
            for (int j = 0; j < 6; j++) {
                changes += (ground[i][j] != ground[i + 1][j] ? 1 : 0) + (ground[i][j] != ground[i][j + 1] ? 1 : 0);
            }
        }
        return changes;
    }

    /** The place with the most air around it near this one. */
    private static Vec3 open(ServerLevel level, BlockPos near) {
        Vec3 best = new Vec3(near.getX(), 70, near.getZ());
        int most = 0;
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        for (int x = -48; x <= 48; x += 8) {
            for (int z = -48; z <= 48; z += 8) {
                int air = 0;
                for (int y = 34; y < 120; y++) {
                    pos.set(near.getX() + x, y, near.getZ() + z);
                    if (level.getBlockState(pos).isAir()) {
                        air++;
                        if (air > most) {
                            most = air;
                            best = new Vec3(pos.getX() + 0.5, y - air / 2, pos.getZ() + 0.5);
                        }
                    } else {
                        air = 0;
                    }
                }
            }
        }
        return best;
    }

    private void next(Step next) {
        step = next;
        ticks = 0;
        idle = 0;
    }

    /** Milliseconds per frame, all together and by stage. */
    private void profile(String what, String pack, List<StageProfiler.Row> rows, java.util.function.ToDoubleFunction<StageProfiler.Row> time) {
        StringBuilder line = new StringBuilder();
        for (StageProfiler.Row row : rows) {
            if (time.applyAsDouble(row) >= 0.01) {
                line.append(String.format(Locale.ROOT, ", %s %.2f", row.stage(), time.applyAsDouble(row)));
            }
        }
        LOGGER.info("[Aetherion compare] {} {} {}: {} ms{}", what, SCENES.get(scene).name, pack,
                String.format(Locale.ROOT, "%.2f", rows.stream().mapToDouble(time).sum()), line);
    }

    private boolean next(Minecraft minecraft) {
        DebugViewports.close();
        if (++pack < packs.size()) {
            next(Step.CHOOSE);
            return false;
        }
        rows.stream().sorted((a, b) -> a.substring(0, 8).compareTo(b.substring(0, 8)))
                .forEach(row -> LOGGER.info("[Aetherion compare] RESULT {}", row));
        tidyUp(minecraft);
        return true;
    }

    /** Everything as it was before, at once: the game may be about to stop. */
    private void tidyUp(Minecraft minecraft) {
        place = null;
        if (minecraft.player == null || minecraft.getSingleplayerServer() == null) {
            return;
        }
        MinecraftServer server = minecraft.getSingleplayerServer();
        minecraft.options.setCameraType(CameraType.FIRST_PERSON);
        UUID id = minecraft.player.getUUID();
        server.submit(() -> {
            arrange(server.getPlayerList().getPlayer(id), VIEWS.get(0)); // back home, without the mobs and blocks
            server.getGameRules().getRule(GameRules.RULE_DAYLIGHT).set(true, server);
            server.getGameRules().getRule(GameRules.RULE_WEATHER_CYCLE).set(true, server);
            server.tickRateManager().setFrozen(false);
        }).join();
        minecraft.options.renderDistance().set(savedDistance);
        if (minecraft.options.graphicsMode().get() != savedGraphics) {
            NativePackSelfTest.graphics(minecraft, savedGraphics);
        }
        ShaderPackManager.disable();
    }
}
