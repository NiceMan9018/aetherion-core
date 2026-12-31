package com.NiceMan9018.AetherionCore.aetherion_core.debug;

import com.NiceMan9018.AetherionCore.aetherion_core.chunk.TerrainRenderer;
import com.NiceMan9018.AetherionCore.aetherion_core.nativepack.NativePacks;
import com.NiceMan9018.AetherionCore.aetherion_core.shader.ShaderPackManager;
import com.NiceMan9018.AetherionCore.aetherion_core.shader.pipeline.PackPipelines;
import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.logging.LogUtils;
import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.client.CloudStatus;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;

/**
 * {@code -PblockTest=<mod id or block id>,...}: is every block of these mods is there under a shader pack? Blocks
 * stand apart high in the sky, eight to a picture, and are pictured twice, in front of a red wall and in front of a green one. Where the two
 * pictures agree the block is there; where it is missing, or only its shape is left, the wall shows through and they
 * differ. First without a pack, then under each of {@code -PblockPacks}: a block that covers far fewer pixels under one
 * is listed in {@code blocktest.txt} with a picture. It tells nothing about whether a block looks right, and a block
 * that covers nothing even without a pack (see-through, or part of a larger structure) is only counted.
 */
final class ModBlockTest {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final String NONE = "off";
    private static final int HEIGHT = 250;
    /** Where the blocks of one picture stand, from the middle: four beside each other, in two rows. */
    private static final int[][] PLACES = {{6, 2}, {2, 2}, {-2, 2}, {-6, 2}, {6, -2}, {2, -2}, {-2, -2}, {-6, -2}};
    private static final int DISTANCE = 7;
    private static final int FOV = 70;
    private static final int PLACED_TICKS = 16;
    private static final int WALL_TICKS = 10;
    private static final int CLEARED_TICKS = 4;
    private static final int FLAGS = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE;

    private enum Step { SETUP, CHOOSE, LOAD, PLACE, SWAP, CLEAR }

    private final List<Block> blocks = new ArrayList<>();
    private final List<String> packs = new ArrayList<>(List.of(NONE));
    /** Per block without a pack: how many pixels it covers, 0 if it does not show. */
    private final Map<Block, Integer> plain = new LinkedHashMap<>();
    private final List<String> report = new ArrayList<>();
    private Step step = Step.SETUP;
    private int ticks;
    private int idle;
    private int pack;
    private int index;
    private int flagged;
    /** The picture in front of the red wall, until the one in front of the green wall. */
    private NativeImage red;
    private Vec3 stand;
    private BlockPos spot;
    private int savedFov;
    private double savedFovEffects;
    private CloudStatus savedClouds;
    private boolean savedHideGui;
    private boolean savedPause;

    ModBlockTest(String wanted, String shaderPacks) {
        List<String> names = Arrays.stream(wanted.split(",")).map(String::strip).filter(name -> !name.isEmpty()).toList();
        for (Block block : BuiltInRegistries.BLOCK) {
            ResourceLocation id = BuiltInRegistries.BLOCK.getKey(block);
            if (!block.defaultBlockState().isAir() && (names.contains(id.getNamespace()) || names.contains(id.toString()))) {
                blocks.add(block);
            }
        }
        Arrays.stream(shaderPacks.split(",")).map(String::strip).filter(name -> !name.isEmpty()).forEach(packs::add);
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
        if (stand != null) {
            minecraft.player.getAbilities().flying = true;
            minecraft.player.setPos(stand);
            minecraft.player.setOldPosAndRot();
            minecraft.player.setDeltaMovement(Vec3.ZERO);
            minecraft.player.setYRot(0.0F);
            minecraft.player.setXRot(0.0F);
            minecraft.player.yRotO = 0.0F;
            minecraft.player.xRotO = 0.0F;
            minecraft.level.setDayTime(6000L);
            minecraft.level.setRainLevel(0.0F);
        }
        String name = packs.get(pack);
        switch (step) {
            case SETUP -> setUp(minecraft);
            case CHOOSE -> {
                if (name.equals(NONE)) {
                    ShaderPackManager.disable();
                } else {
                    ShaderPackManager.select(name, message -> LOGGER.info("[Aetherion blocks] {}", message));
                }
                next(Step.LOAD);
            }
            case LOAD -> {
                boolean running = name.equals(NONE) || PackPipelines.isActive() || NativePacks.describe() != null;
                TerrainRenderer terrain = TerrainRenderer.primary();
                idle = running && terrain != null && terrain.isIdle() ? idle + 1 : 0;
                if (ticks > 100 && idle >= 40) {
                    index = 0;
                    next(Step.PLACE);
                } else if (ticks > 1200) {
                    report.add(name + ": DID NOT START");
                    return nextPack(minecraft);
                }
            }
            case PLACE -> {
                if (index >= blocks.size()) {
                    return nextPack(minecraft);
                }
                if (ticks == 1) {
                    LOGGER.info("[Aetherion blocks] {} {}/{} {}", name, index + 1, blocks.size(),
                            batch().stream().map(BuiltInRegistries.BLOCK::getKey).toList());
                    wall(minecraft, Blocks.RED_CONCRETE.defaultBlockState());
                    set(minecraft, batch());
                } else if (ticks >= PLACED_TICKS) {
                    red = shot(minecraft);
                    wall(minecraft, Blocks.LIME_CONCRETE.defaultBlockState());
                    next(Step.SWAP);
                }
            }
            case SWAP -> {
                if (ticks >= WALL_TICKS) {
                    look(minecraft, name);
                    red.close();
                    set(minecraft, java.util.Collections.nCopies(PLACES.length, Blocks.AIR));
                    next(Step.CLEAR);
                }
            }
            case CLEAR -> {
                if (ticks >= CLEARED_TICKS) {
                    index += PLACES.length;
                    next(Step.PLACE);
                }
            }
        }
        return false;
    }

    private void setUp(Minecraft minecraft) {
        MinecraftServer server = minecraft.getSingleplayerServer();
        savedClouds = minecraft.options.cloudStatus().get();
        savedHideGui = minecraft.options.hideGui;
        savedPause = minecraft.options.pauseOnLostFocus;
        minecraft.options.cloudStatus().set(CloudStatus.OFF);
        minecraft.options.hideGui = true;
        minecraft.options.pauseOnLostFocus = false;
        // The places in the pictures are worked out from the field of view, which flying would widen.
        savedFov = minecraft.options.fov().get();
        savedFovEffects = minecraft.options.fovEffectScale().get();
        minecraft.options.fov().set(FOV);
        minecraft.options.fovEffectScale().set(0.0);
        stand = new Vec3(Math.floor(minecraft.player.getX()) + 0.5, HEIGHT, Math.floor(minecraft.player.getZ()) + 0.5);
        spot = BlockPos.containing(stand.x, stand.y + minecraft.player.getEyeHeight(), stand.z + DISTANCE);
        var id = minecraft.player.getUUID();
        server.submit(() -> {
            server.getGameRules().getRule(GameRules.RULE_DAYLIGHT).set(false, server);
            server.overworld().setDayTime(6000L);
            ServerPlayer player = server.getPlayerList().getPlayer(id);
            player.getAbilities().flying = true;
            player.onUpdateAbilities();
            player.teleportTo(server.overworld(), stand.x, stand.y, stand.z, 0.0F, 0.0F);
        }).join();
        LOGGER.info("[Aetherion blocks] {} blocks under {}", blocks.size(), packs);
        next(Step.CHOOSE);
    }

    private List<Block> batch() {
        return blocks.subList(index, Math.min(index + PLACES.length, blocks.size()));
    }

    private void look(Minecraft minecraft, String name) {
        try (NativeImage green = shot(minecraft)) {
            List<Block> batch = batch();
            for (int place = 0; place < batch.size(); place++) {
                Block block = batch.get(place);
                // A block that needs a neighbour it does not have here drops off: nothing to judge then.
                if (!minecraft.level.getBlockState(spot.offset(PLACES[place][0], PLACES[place][1], 0)).is(block)) {
                    if (name.equals(NONE)) {
                        plain.put(block, 0);
                    }
                    continue;
                }
                judge(minecraft, name, block, covered(minecraft, green, PLACES[place]));
            }
        }
    }

    /** How much of the block at this place is there: the part of the picture around it that the wall does not change. */
    private int covered(Minecraft minecraft, NativeImage green, int[] place) {
        int width = Math.min(red.getWidth(), green.getWidth());
        int height = Math.min(red.getHeight(), green.getHeight());
        // Pixels per block at the blocks' distance.
        double scale = height / 2.0 / (DISTANCE * Math.tan(Math.toRadians(FOV / 2.0)));
        double up = spot.getY() + place[1] + 0.5 - (stand.y + minecraft.player.getEyeHeight());
        // The camera looks south, so east is on the left.
        double x = width / 2.0 - place[0] * scale;
        double y = height / 2.0 - up * scale;
        int reach = (int) (1.6 * scale);
        int count = same(red, green, Math.max(0, (int) x - reach), Math.max(0, (int) y - reach),
                Math.min(width, (int) x + reach), Math.min(height, (int) y + reach));
        return count > 100 ? count : 0;
    }

    private void judge(Minecraft minecraft, String name, Block block, int covered) {
        ResourceLocation id = BuiltInRegistries.BLOCK.getKey(block);
        if (name.equals(NONE)) {
            plain.put(block, covered);
            return;
        }
        int before = plain.getOrDefault(block, 0);
        if (before > 0 && covered < before * 6 / 10) {
            report.add(name + ": " + (covered < before / 4 ? "MISSING " : "PARTLY  ") + id + " (" + covered + " of " + before + " pixels)");
            flagged++;
            Screenshot.grab(minecraft.gameDirectory, "blocktest_" + pack + "_" + id.getNamespace() + "_" + id.getPath() + ".png",
                    minecraft.getMainRenderTarget(), message -> {
                    });
        }
    }

    /** Pixels of this part of the pictures that the colour of the wall does not change. */
    private static int same(NativeImage a, NativeImage b, int x0, int y0, int x1, int y1) {
        int count = 0;
        for (int y = y0; y < y1; y++) {
            for (int x = x0; x < x1; x++) {
                int p = a.getPixelRGBA(x, y);
                int q = b.getPixelRGBA(x, y);
                int most = 0;
                for (int shift = 0; shift < 24; shift += 8) {
                    most = Math.max(most, Math.abs((p >> shift & 0xFF) - (q >> shift & 0xFF)));
                }
                if (most <= 24) {
                    count++;
                }
            }
        }
        return count;
    }

    private static NativeImage shot(Minecraft minecraft) {
        return Screenshot.takeScreenshot(minecraft.getMainRenderTarget());
    }

    private void wall(Minecraft minecraft, BlockState state) {
        MinecraftServer server = minecraft.getSingleplayerServer();
        server.submit(() -> {
            for (int x = -14; x <= 14; x++) {
                for (int y = -9; y <= 9; y++) {
                    server.overworld().setBlock(spot.offset(x, y, 3), state, FLAGS);
                }
            }
        }).join();
    }

    /** One block at each place, each with a barrier under it: rails, carpets and the like drop without ground. */
    private void set(Minecraft minecraft, List<Block> set) {
        MinecraftServer server = minecraft.getSingleplayerServer();
        server.submit(() -> {
            for (int place = 0; place < set.size(); place++) {
                BlockPos pos = spot.offset(PLACES[place][0], PLACES[place][1], 0);
                server.overworld().setBlock(pos.below(), Blocks.BARRIER.defaultBlockState(), FLAGS);
                try {
                    server.overworld().setBlock(pos, set.get(place).defaultBlockState(), FLAGS);
                } catch (RuntimeException e) {
                    // Some mods' blocks cannot be set as they come; the run goes on without them.
                    LOGGER.warn("[Aetherion blocks] could not place {}", BuiltInRegistries.BLOCK.getKey(set.get(place)), e);
                    server.overworld().removeBlockEntity(pos);
                    server.overworld().setBlock(pos, Blocks.AIR.defaultBlockState(), FLAGS);
                }
            }
        }).join();
    }

    private boolean nextPack(Minecraft minecraft) {
        if (++pack < packs.size()) {
            next(Step.CHOOSE);
            return false;
        }
        pack = 0;
        ShaderPackManager.disable();
        minecraft.options.cloudStatus().set(savedClouds);
        minecraft.options.hideGui = savedHideGui;
        minecraft.options.pauseOnLostFocus = savedPause;
        minecraft.options.fov().set(savedFov);
        minecraft.options.fovEffectScale().set(savedFovEffects);
        long showing = plain.values().stream().filter(pixels -> pixels > 0).count();
        report.add(0, blocks.size() + " blocks, " + showing + " show on their own without a pack; packs: " + packs.subList(1, packs.size())
                + "; missing or partly missing: " + flagged);
        plain.forEach((block, pixels) -> {
            if (pixels == 0) {
                report.add("not tested (does not show or stay on its own): " + BuiltInRegistries.BLOCK.getKey(block));
            }
        });
        try {
            Files.write(minecraft.gameDirectory.toPath().resolve("blocktest.txt"), report);
        } catch (IOException e) {
            LOGGER.error("[Aetherion blocks] report not written", e);
        }
        report.forEach(line -> LOGGER.info("[Aetherion blocks] RESULT {}", line));
        return true;
    }

    private void next(Step next) {
        step = next;
        ticks = 0;
    }
}
