package com.NiceMan9018.AetherionCore.aetherion_core.debug;

import com.NiceMan9018.AetherionCore.aetherion_core.chunk.TerrainRenderer;
import com.NiceMan9018.AetherionCore.aetherion_core.chunk.compile.TranslucentOrder;
import com.mojang.logging.LogUtils;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;

/**
 * Phase 7.5: translucent sorting in the player's world ({@link TerrainRenderer#auditTranslucency}).
 * Three stained glass walls (red, green, blue; 7 × 5 blocks) stand 6, 19 and 37 blocks ahead, across
 * section borders. With the camera still, every translucent section in view is sorted for the camera,
 * its quads are back to front on the GPU, and no section is drawn before one it can hide. Then the
 * camera moves 4 blocks sideways: within 20 ticks every section is sorted again for the new place.
 */
final class TranslucentSelfTest {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final int[] DISTANCES = {6, 19, 37};
    private static final Block[] GLASS = {Blocks.RED_STAINED_GLASS, Blocks.GREEN_STAINED_GLASS, Blocks.BLUE_STAINED_GLASS};

    private final BiConsumer<String, Boolean> check;
    private final String label;
    private final Map<BlockPos, BlockState> saved = new HashMap<>();
    private Vec3 start;
    private int settledAt = -1;

    TranslucentSelfTest(BiConsumer<String, Boolean> check, String label) {
        this.check = check;
        this.label = label;
    }

    /** One client tick; {@code move} sets the pinned camera position. Returns true when done. */
    boolean tick(Minecraft minecraft, int ticks, Vec3 cameraPos, float yaw, Consumer<Vec3> move) {
        TerrainRenderer terrain = TerrainRenderer.primary();
        if (terrain == null) {
            check.accept(label + " translucency: Aetherion's renderer is active", false);
            return true;
        }
        if (ticks == 1) {
            start = cameraPos;
            build(minecraft, cameraPos, yaw);
        } else if (settledAt < 0 && ticks >= 40 && terrain.isIdle() && terrain.pendingBuilds() == 0 || settledAt < 0 && ticks > 600) {
            settledAt = ticks;
        } else if (settledAt > 0 && ticks == settledAt + 10) {
            Vec3 eye = minecraft.gameRenderer.getMainCamera().getPosition();
            report("camera still", terrain.auditTranslucency(eye), true);
            // Negative control: quads front to back and sections nearest first; the audit must see both.
            TranslucentOrder.frontToBackForTest = true;
            TerrainRenderer.nearFirstForTest = true;
            terrain.resortAllForTest();
        } else if (settledAt > 0 && ticks == settledAt + 25) {
            Vec3 eye = minecraft.gameRenderer.getMainCamera().getPosition();
            TerrainRenderer.TranslucentAudit broken = terrain.auditTranslucency(eye);
            TranslucentOrder.frontToBackForTest = false;
            TerrainRenderer.nearFirstForTest = false;
            terrain.resortAllForTest();
            LOGGER.info("[Aetherion self-test] {} translucency, deliberately wrong order: {}", label, broken);
            check.accept(String.format(Locale.ROOT, "%s translucency: the audit catches a wrong order (front to back: %d of %d sections; nearest first: %d pairs)",
                    label, broken.quadErrors(), broken.sections(), broken.orderErrors()),
                    broken.quadErrors() > broken.sections() / 2 && broken.orderErrors() > 0);
            double radians = Math.toRadians(yaw);
            move.accept(start.add(Math.cos(radians) * 4.0, 0.0, Math.sin(radians) * 4.0)); // sideways
        } else if (settledAt > 0 && ticks == settledAt + 45) {
            Vec3 eye = minecraft.gameRenderer.getMainCamera().getPosition();
            report("after moving 4 blocks", terrain.auditTranslucency(eye), false);
            move.accept(start);
            restore(minecraft);
            return true;
        }
        return false;
    }

    private void report(String when, TerrainRenderer.TranslucentAudit audit, boolean expectGlass) {
        LOGGER.info("[Aetherion self-test] {} translucency, {}: {}", label, when, audit);
        if (expectGlass) {
            check.accept(String.format(Locale.ROOT, "%s translucency: glass walls in view (%d translucent sections, %d quads)",
                    label, audit.sections(), audit.quads()), audit.sections() >= 3);
        }
        check.accept(String.format(Locale.ROOT, "%s translucency, %s: quads on the GPU back to front in every section (%d of %d out of order)",
                label, when, audit.quadErrors(), audit.sections()), audit.quadErrors() == 0);
        check.accept(String.format(Locale.ROOT, "%s translucency, %s: no section drawn before one it can hide (%d pairs)",
                label, when, audit.orderErrors()), audit.orderErrors() == 0);
        check.accept(String.format(Locale.ROOT, "%s translucency, %s: every section sorted for the camera (%d stale, up to %.1f blocks)",
                label, when, audit.stale(), audit.staleMax()), audit.stale() == 0);
    }

    private void build(Minecraft minecraft, Vec3 camera, float yaw) {
        MinecraftServer server = minecraft.getSingleplayerServer();
        if (server == null || minecraft.level == null) {
            return;
        }
        var dimension = minecraft.level.dimension();
        double radians = Math.toRadians(yaw);
        Vec3 forward = new Vec3(-Math.sin(radians), 0.0, Math.cos(radians));
        Vec3 right = new Vec3(Math.cos(radians), 0.0, Math.sin(radians));
        server.submit(() -> {
            ServerLevel level = server.getLevel(dimension);
            if (level == null) {
                return;
            }
            for (int wall = 0; wall < DISTANCES.length; wall++) {
                Vec3 centre = camera.add(forward.scale(DISTANCES[wall]));
                for (int across = -3; across <= 3; across++) {
                    for (int up = -1; up <= 3; up++) {
                        BlockPos pos = BlockPos.containing(centre.add(right.scale(across)).add(0.0, up, 0.0));
                        saved.putIfAbsent(pos, withoutLeftover(level, pos));
                        level.setBlock(pos, GLASS[wall].defaultBlockState(), Block.UPDATE_CLIENTS);
                    }
                }
            }
        }).join();
    }

    void restore(Minecraft minecraft) {
        TranslucentOrder.frontToBackForTest = false;
        TerrainRenderer.nearFirstForTest = false;
        MinecraftServer server = minecraft.getSingleplayerServer();
        if (server == null || minecraft.level == null || saved.isEmpty()) {
            return;
        }
        var dimension = minecraft.level.dimension();
        Map<BlockPos, BlockState> blocks = new HashMap<>(saved);
        saved.clear();
        server.execute(() -> {
            ServerLevel level = server.getLevel(dimension);
            if (level != null) {
                blocks.forEach((pos, state) -> level.setBlock(pos, state, Block.UPDATE_CLIENTS));
            }
        });
    }

    /** What stands at {@code pos}; a wall that a stopped run left in the world counts as the meadow it replaced. */
    private static BlockState withoutLeftover(ServerLevel level, BlockPos pos) {
        BlockState state = level.getBlockState(pos);
        for (Block glass : GLASS) {
            if (state.is(glass)) {
                BlockState below = level.getBlockState(pos.below());
                return (below.is(Blocks.DIRT) ? Blocks.GRASS_BLOCK : Blocks.AIR).defaultBlockState();
            }
        }
        return state;
    }
}
