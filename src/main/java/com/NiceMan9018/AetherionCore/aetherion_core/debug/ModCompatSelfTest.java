package com.NiceMan9018.AetherionCore.aetherion_core.debug;

import com.NiceMan9018.AetherionCore.aetherion_core.AetherionConfig;
import com.NiceMan9018.AetherionCore.aetherion_core.shader.ShaderPackManager;
import com.NiceMan9018.AetherionCore.aetherion_core.shader.pipeline.PackPipelines;
import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.logging.LogUtils;
import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.function.BiConsumer;
import javax.annotation.Nullable;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.Property;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;

/**
 * Phase 5.2: other mods' blocks, run only when one of them is loaded ({@code -PwithMods}). Each
 * block is placed straight ahead of a pinned camera, at the screen centre, and checked:
 * <ul>
 * <li>it is visible (the vanilla frame differs from the frame without it),</li>
 * <li>Aetherion's terrain renderer draws it like vanilla's chunk renderer does,</li>
 * <li>under the gbuffers test pack, the pack's programs draw it with its id from block.properties.</li>
 * </ul>
 * Blocks drawn by another mod's own renderer (Create's Flywheel instancing) must fall back to
 * vanilla's block entity renderer under the pack ({@code FlywheelShaderStateMixin}).
 */
final class ModCompatSelfTest {
    private static final Logger LOGGER = LogUtils.getLogger();

    /** A block to test; {@code wall} places a 3x3 wall (connected textures), {@code ownRenderer} = not meshed by the terrain renderer. */
    private record Kind(String label, String id, boolean wall, int packId, boolean ownRenderer) {
    }

    private static final List<Kind> KINDS = List.of(
            new Kind("Create andesite casing (connected textures through ModelData)", "create:andesite_casing", true, 10003, false),
            new Kind("FramedBlocks framed cube (BakedModel reading ModelData)", "framedblocks:framed_cube", false, 10004, false),
            new Kind("Create cogwheel (block entity, Flywheel)", "create:cogwheel", false, 10005, true));

    private enum Step { SETUP, PLACE, VANILLA, EMPTY, PACK_SELECT, PACK_PLACE, PACK_READ, PACK_OFF, DONE }

    private static final int SETTLE = 60;
    private static final float DISTANCE = 4.0F;

    private final BiConsumer<String, Boolean> check;
    private final List<Kind> kinds = new ArrayList<>();
    private int index;
    private Step step = Step.SETUP;
    private int ticks;
    @Nullable
    private Vec3 pinnedPos;
    @Nullable
    private NativeImage aetherion;
    @Nullable
    private NativeImage vanilla;
    private final Map<BlockPos, BlockState> originals = new LinkedHashMap<>();
    /** Per kind: the centre pixels where the vanilla frame shows the block (see-through blocks cover only part). */
    private final List<boolean[]> masks = new ArrayList<>();
    private final boolean savedTerrain = AetherionConfig.terrainRenderer;
    private boolean savedHideGui;
    private long savedDayTime = -1;
    private boolean savedDaylightCycle = true;
    private int framesAtPack;

    ModCompatSelfTest(BiConsumer<String, Boolean> check) {
        this.check = check;
        for (Kind kind : KINDS) {
            if (block(kind).isPresent()) {
                kinds.add(kind);
            }
        }
    }

    /** True when at least one of the tested mods is loaded. */
    static boolean anyLoaded() {
        return KINDS.stream().anyMatch(kind -> block(kind).isPresent());
    }

    /** Flywheel's {@code BackendManager.isBackendOn()}, or null without Flywheel (no compile dependency). */
    @Nullable
    private static Boolean flywheelBackendOn() {
        try {
            return (Boolean) Class.forName("dev.engine_room.flywheel.api.backend.BackendManager").getMethod("isBackendOn").invoke(null);
        } catch (ReflectiveOperationException | LinkageError e) {
            return null;
        }
    }

    private static Optional<Block> block(Kind kind) {
        return BuiltInRegistries.BLOCK.getOptional(ResourceLocation.parse(kind.id()));
    }

    /** Advances the test by one client tick; returns true when finished. */
    boolean tick(Minecraft minecraft) {
        if (minecraft.player == null || minecraft.level == null || minecraft.getSingleplayerServer() == null) {
            check.accept("mods: world still loaded", false);
            return true;
        }
        if (minecraft.screen != null) {
            minecraft.setScreen(null);
        }
        pin(minecraft.player);
        ticks++;
        Kind kind = index < kinds.size() ? kinds.get(index) : null;
        switch (step) {
            case SETUP -> {
                LOGGER.info("[Aetherion self-test] mods: testing {}", kinds.stream().map(Kind::id).toList());
                savedHideGui = minecraft.options.hideGui;
                minecraft.options.hideGui = true;
                // Snap to a block centre facing south, so the block 4 ahead is centred on screen.
                Vec3 p = minecraft.player.position();
                pinnedPos = new Vec3(Math.floor(p.x) + 0.5, p.y, Math.floor(p.z) + 0.5);
                pinTime(minecraft);
                next(Step.PLACE);
            }
            case PLACE -> {
                if (ticks == 1) {
                    setRenderer(minecraft, true);
                    place(minecraft, kind, true);
                } else if (ticks >= SETTLE) {
                    describe(minecraft, kind, "Aetherion frame");
                    aetherion = Screenshot.takeScreenshot(minecraft.getMainRenderTarget());
                    Screenshot.grab(minecraft.gameDirectory, "aetherion_mods_" + index + "_aetherion.png", minecraft.getMainRenderTarget(), m -> {
                    });
                    setRenderer(minecraft, false);
                    next(Step.VANILLA);
                }
            }
            case VANILLA -> {
                if (ticks >= SETTLE + 20) {
                    describe(minecraft, kind, "vanilla frame");
                    vanilla = Screenshot.takeScreenshot(minecraft.getMainRenderTarget());
                    Screenshot.grab(minecraft.gameDirectory, "aetherion_mods_" + index + ".png", minecraft.getMainRenderTarget(), m -> {
                    });
                    restore(minecraft);
                    next(Step.EMPTY);
                }
            }
            case EMPTY -> {
                if (ticks >= SETTLE) {
                    NativeImage empty = Screenshot.takeScreenshot(minecraft.getMainRenderTarget());
                    compare(minecraft, kind, empty);
                    empty.close();
                    aetherion.close();
                    vanilla.close();
                    aetherion = vanilla = null;
                    index++;
                    next(index < kinds.size() ? Step.PLACE : Step.PACK_SELECT);
                }
            }
            case PACK_SELECT -> {
                if (ticks == 1) {
                    setRenderer(minecraft, true);
                    index = 0;
                    try {
                        String name = PackSelfTest.installGbuffersTestPack();
                        framesAtPack = PackPipelines.framesRun;
                        ShaderPackManager.select(name, message -> LOGGER.info("[Aetherion self-test] mods: {}", message));
                    } catch (IOException e) {
                        check.accept("mods: test pack installed (" + e + ")", false);
                        next(Step.PACK_OFF);
                    }
                } else if (ShaderPackManager.current() != null && PackPipelines.framesRun >= framesAtPack + 20) {
                    next(Step.PACK_PLACE);
                } else if (ticks > 400) {
                    check.accept("mods: test pack running within 400 ticks", false);
                    next(Step.PACK_OFF);
                }
            }
            case PACK_PLACE -> {
                if (ticks == 1) {
                    place(minecraft, kind, false);
                } else if (ticks >= SETTLE) {
                    readPack(kind);
                    Screenshot.grab(minecraft.gameDirectory, "aetherion_mods_" + index + "_pack.png", minecraft.getMainRenderTarget(), m -> {
                    });
                    restore(minecraft);
                    index++;
                    next(index < kinds.size() ? Step.PACK_PLACE : Step.PACK_OFF);
                }
            }
            case PACK_OFF -> {
                if (ticks == 1) {
                    ShaderPackManager.disable();
                } else if (ticks >= 20) {
                    Boolean on = flywheelBackendOn();
                    if (on != null) {
                        check.accept("mods: Flywheel's instancing is back on after the pack (backend on: " + on + ")", on);
                    }
                    finish(minecraft);
                    return true;
                }
            }
            default -> {
                return true;
            }
        }
        return false;
    }

    private void compare(Minecraft minecraft, Kind kind, NativeImage empty) {
        // The window can be resized between the three screenshots: compare where all three have pixels.
        int w = Math.min(empty.getWidth(), Math.min(vanilla.getWidth(), aetherion.getWidth()));
        int h = Math.min(empty.getHeight(), Math.min(vanilla.getHeight(), aetherion.getHeight()));
        int x0 = w * 47 / 100, x1 = w * 53 / 100, y0 = h * 45 / 100, y1 = h * 55 / 100;
        double visible = meanDifference(vanilla, empty, x0, y0, x1, y1);
        boolean[] mask = new boolean[(x1 - x0) * (y1 - y0)];
        for (int y = y0; y < y1; y++) {
            for (int x = x0; x < x1; x++) {
                mask[(y - y0) * (x1 - x0) + x - x0] = meanDifference(vanilla, empty, x, y, x + 1, y + 1) > 20.0;
            }
        }
        masks.add(mask);
        double drawn = meanDifference(aetherion, vanilla, x0, y0, x1, y1);
        check.accept(String.format(Locale.ROOT, "mods: %s is visible (%.1f from the frame without it)", kind.label(), visible), visible > 10.0);
        check.accept(String.format(Locale.ROOT, "mods: %s drawn by Aetherion like vanilla (mean difference %.2f)", kind.label(), drawn),
                drawn < 4.0);
    }

    /**
     * colortex5 of the gbuffers test pack: terrain writes (stage, 1, mc_Entity, check), block
     * entities (stage, 6, blockEntityId, 0). Counts the centre pixels carrying this block's id.
     */
    private void readPack(Kind kind) {
        PackPipelines.TargetImage image = PackPipelines.readTarget(5);
        if (image == null) {
            check.accept("mods: colortex5 read back", false);
            return;
        }
        int w = image.width();
        int h = image.height();
        float[] d = image.data();
        int x0 = w * 47 / 100, x1 = w * 53 / 100, y0 = h * 45 / 100, y1 = h * 55 / 100;
        boolean[] mask = index < masks.size() ? masks.get(index) : null;
        int total = 0, terrain = 0, blockEntity = 0, unmarked = 0;
        for (int y = y0; y < y1; y++) {
            for (int x = x0; x < x1; x++) {
                // Screen rows from the top (the mask), target rows from the bottom.
                if (mask == null || mask.length != (x1 - x0) * (y1 - y0) || !mask[(y - y0) * (x1 - x0) + x - x0]) {
                    continue;
                }
                int i = ((h - 1 - y) * w + x) * 4;
                total++;
                if (d[i + 1] == 1.0F && d[i + 2] == kind.packId()) {
                    terrain++;
                } else if (d[i + 1] == 6.0F && d[i + 2] == kind.packId()) {
                    blockEntity++;
                } else if (d[i + 1] == 0.0F) {
                    unmarked++;
                }
            }
        }
        String counts = String.format(Locale.ROOT, "%d terrain, %d block entity, %d unmarked of the %d centre pixels showing it",
                terrain, blockEntity, unmarked, total);
        if (kind.ownRenderer()) {
            Boolean on = flywheelBackendOn();
            if (on != null) {
                check.accept("mods: Flywheel's instancing is off while the pack draws the world (backend on: " + on + ")", !on);
            }
            // Flywheel turns its instancing off under the pack (FlywheelShaderStateMixin); vanilla's
            // block entity renderer then draws it through gbuffers_block.
            check.accept("mods: under the pack, " + kind.label() + " falls back to vanilla's renderer, drawn by gbuffers_block"
                    + " with blockEntityId " + kind.packId() + " (" + counts + ")", total > 500 && blockEntity > total * 95 / 100);
            return;
        }
        check.accept("mods: under the pack, " + kind.label() + " drawn by gbuffers_terrain with mc_Entity " + kind.packId()
                + " (" + counts + ")", total > 500 && terrain > total * 95 / 100);
    }

    // ------------------------------------------------------------------ world

    @Nullable
    private BlockPos centre;

    /** What the client has at the tested spot when a frame is taken (diagnosis of a missing block). */
    private void describe(Minecraft minecraft, Kind kind, String when) {
        if (centre == null) {
            return;
        }
        BlockState state = minecraft.level.getBlockState(centre);
        net.minecraft.world.level.block.entity.BlockEntity be = minecraft.level.getBlockEntity(centre);
        LOGGER.info("[Aetherion self-test] mods: {} of {}: client has {} with block entity {}{}", when, kind.id(), state,
                be == null ? "none" : be.getType(), be != null && be.isRemoved() ? " (removed)" : "");
    }

    private void place(Minecraft minecraft, Kind kind, boolean log) {
        MinecraftServer server = minecraft.getSingleplayerServer();
        ResourceKey<Level> dimension = minecraft.level.dimension();
        Vec3 eye = pinnedPos.add(0.0, minecraft.player.getEyeHeight(), 0.0);
        BlockPos centre = BlockPos.containing(eye.x, eye.y, eye.z + DISTANCE);
        this.centre = centre;
        Block block = block(kind).orElseThrow();
        server.submit(() -> {
            ServerLevel level = server.getLevel(dimension);
            BlockState state = facingSouth(block.defaultBlockState());
            int r = kind.wall() ? 1 : 0;
            for (int dx = -r; dx <= r; dx++) {
                for (int dy = -r; dy <= r; dy++) {
                    BlockPos pos = centre.offset(dx, dy, 0);
                    originals.putIfAbsent(pos.immutable(), level.getBlockState(pos));
                    level.setBlock(pos, state, Block.UPDATE_ALL);
                }
            }
        }).join();
        if (log) {
            LOGGER.info("[Aetherion self-test] mods: placed {} at {}", kind.id(), centre);
        }
    }

    /** A block with an axis or facing property turned towards the camera (north-south). */
    @SuppressWarnings({"unchecked", "rawtypes"})
    private static BlockState facingSouth(BlockState state) {
        for (Property<?> property : state.getProperties()) {
            if (property.getName().equals("axis") && property.getPossibleValues().contains(Direction.Axis.Z)) {
                return state.setValue((Property) property, Direction.Axis.Z);
            }
            if (property.getName().equals("facing") && property.getPossibleValues().contains(Direction.NORTH)) {
                return state.setValue((Property) property, Direction.NORTH);
            }
        }
        return state;
    }

    private void restore(Minecraft minecraft) {
        MinecraftServer server = minecraft.getSingleplayerServer();
        ResourceKey<Level> dimension = minecraft.level.dimension();
        Map<BlockPos, BlockState> states = new LinkedHashMap<>(originals);
        originals.clear();
        server.submit(() -> {
            ServerLevel level = server.getLevel(dimension);
            states.forEach((pos, state) -> level.setBlock(pos, state, Block.UPDATE_ALL));
        }).join();
    }

    private static void setRenderer(Minecraft minecraft, boolean aetherion) {
        if (AetherionConfig.terrainRenderer != aetherion) {
            AetherionConfig.terrainRenderer = aetherion;
            minecraft.levelRenderer.allChanged();
        }
    }

    private void pin(LocalPlayer player) {
        if (pinnedPos == null) {
            return;
        }
        player.setPos(pinnedPos);
        player.xo = player.xOld = pinnedPos.x;
        player.yo = player.yOld = pinnedPos.y;
        player.zo = player.zOld = pinnedPos.z;
        player.setDeltaMovement(Vec3.ZERO);
        player.setYRot(0.0F);
        player.setXRot(0.0F);
        player.yRotO = 0.0F;
        player.xRotO = 0.0F;
        player.setYHeadRot(0.0F);
        player.yHeadRotO = 0.0F;
    }

    private void pinTime(Minecraft minecraft) {
        MinecraftServer server = minecraft.getSingleplayerServer();
        ResourceKey<Level> dimension = minecraft.level.dimension();
        server.submit(() -> {
            ServerLevel level = server.getLevel(dimension);
            savedDayTime = level.getDayTime();
            savedDaylightCycle = level.getGameRules().getBoolean(GameRules.RULE_DAYLIGHT);
            level.getGameRules().getRule(GameRules.RULE_DAYLIGHT).set(false, server);
            level.setDayTime(6000L);
        }).join();
    }

    private void finish(Minecraft minecraft) {
        if (!originals.isEmpty()) {
            restore(minecraft);
        }
        setRenderer(minecraft, savedTerrain);
        minecraft.options.hideGui = savedHideGui;
        pinnedPos = null;
        MinecraftServer server = minecraft.getSingleplayerServer();
        ResourceKey<Level> dimension = minecraft.level.dimension();
        long dayTime = savedDayTime;
        boolean cycle = savedDaylightCycle;
        if (dayTime >= 0) {
            server.execute(() -> {
                ServerLevel level = server.getLevel(dimension);
                level.setDayTime(dayTime);
                level.getGameRules().getRule(GameRules.RULE_DAYLIGHT).set(cycle, server);
            });
        }
        step = Step.DONE;
    }

    private void next(Step next) {
        step = next;
        ticks = 0;
    }

    private static double meanDifference(NativeImage a, NativeImage b, int x0, int y0, int x1, int y1) {
        long sum = 0;
        long count = 0;
        for (int y = y0; y < y1; y++) {
            for (int x = x0; x < x1; x++) {
                int p = a.getPixelRGBA(x, y);
                int q = b.getPixelRGBA(x, y);
                for (int shift = 0; shift < 24; shift += 8) {
                    sum += Math.abs((p >> shift & 0xFF) - (q >> shift & 0xFF));
                }
                count += 3;
            }
        }
        return count == 0 ? 0.0 : (double) sum / count;
    }
}
