package com.NiceMan9018.AetherionCore.aetherion_core.debug;

import com.NiceMan9018.AetherionCore.aetherion_core.Aetherion_core;
import com.NiceMan9018.AetherionCore.aetherion_core.shader.ShaderPackManager;
import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.logging.LogUtils;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import javax.annotation.Nullable;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RenderFrameEvent;
import org.slf4j.Logger;

/**
 * Diagnosis ({@code -PframeDump=<pack>}): loads the pack, stops time at noon, stands the player on
 * the nearest shore facing the water, walks forward and back with the view frozen ({@code walk}), then swings the camera on the clock (pitch ±25° every 1.5 s; in
 * {@code timedYaw} also yaw ±20° every 2.3 s) at full frame rate, saving every 15th frame to
 * {@code run/framedump/<view>_<n>.png}: water reflections, the hand and terrain while the view moves,
 * as in a player's recording. No checks.
 */
@EventBusSubscriber(modid = Aetherion_core.MODID, value = Dist.CLIENT)
final class FrameDump {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final int FRAMES = 24;
    private static final int SETTLE_FRAMES = 90;

    /** {@code pitchStep}: 0 for a pitch swing only, 1 to swing yaw too. */
    private record View(String name, float yawOffset, float pitch, float pitchStep) {
    }

    private static final List<View> VIEWS = List.of(new View("walk", 0.0F, 20.0F, 0.0F), new View("timed", 20.0F, 50.0F, 0.0F),
            new View("timedYaw", 20.0F, 45.0F, 1.0F));
    /** {@code walk}: yaw and pitch frozen, W for 0.8 s then S for 0.8 s, with the game's own movement and bobbing. */
    private static boolean walking() {
        return VIEWS.get(viewIndex).name().equals("walk");
    }
    /** Frames between saved frames: the camera moves on the clock at full frame rate (saving every frame slowed the game to ~20 FPS). */
    private static final int EVERY = 15;
    private static long start;

    @Nullable
    private static Vec3 pinnedPos;
    private static float baseYaw;
    private static int viewIndex = -1;
    private static int frame;
    private static volatile boolean done;

    private final String pack;
    private int ticks;
    private boolean selected;

    FrameDump(String pack) {
        this.pack = pack;
    }

    @SubscribeEvent
    static void onFramePre(RenderFrameEvent.Pre event) {
        LocalPlayer player = Minecraft.getInstance().player;
        if (pinnedPos == null || player == null || viewIndex < 0 || viewIndex >= VIEWS.size()) {
            return;
        }
        View view = VIEWS.get(viewIndex);
        float yaw = baseYaw + view.yawOffset();
        if (start == 0L) {
            start = System.nanoTime();
        }
        double t = (System.nanoTime() - start) / 1.0e9;
        if (walking()) {
            Minecraft minecraft = Minecraft.getInstance();
            boolean forward = ((long) (t / 0.8)) % 2 == 0;
            minecraft.options.keyUp.setDown(forward);
            minecraft.options.keyDown.setDown(!forward);
            float pitch = view.pitch();
            player.setYRot(yaw);
            player.setXRot(pitch);
            player.yRotO = yaw;
            player.xRotO = pitch;
            player.setYHeadRot(yaw);
            player.yHeadRotO = yaw;
            return;
        }
        float pitch = view.pitch() + 25.0F * (float) Math.sin(t * Math.PI * 2.0 / 1.5);
        yaw += view.pitchStep() * 20.0F * (float) Math.sin(t * Math.PI * 2.0 / 2.3);
        player.setPos(pinnedPos);
        player.xo = player.xOld = pinnedPos.x;
        player.yo = player.yOld = pinnedPos.y;
        player.zo = player.zOld = pinnedPos.z;
        player.setDeltaMovement(Vec3.ZERO);
        player.setYRot(yaw);
        player.setXRot(pitch);
        player.yRotO = yaw;
        player.xRotO = pitch;
        player.setYHeadRot(yaw);
        player.yHeadRotO = yaw;
    }

    @SubscribeEvent
    static void onFramePost(RenderFrameEvent.Post event) {
        if (pinnedPos == null || viewIndex < 0 || viewIndex >= VIEWS.size()) {
            return;
        }
        Minecraft minecraft = Minecraft.getInstance();
        frame++;
        int every = walking() ? 4 : EVERY;
        if (frame > SETTLE_FRAMES && frame <= SETTLE_FRAMES + FRAMES * every && (frame - SETTLE_FRAMES) % every == 0) {
            int n = (frame - SETTLE_FRAMES) / every;
            Path out = minecraft.gameDirectory.toPath().resolve("framedump").resolve(VIEWS.get(viewIndex).name() + "_" + (n < 10 ? "0" : "") + n + ".png");
            try (NativeImage image = Screenshot.takeScreenshot(minecraft.getMainRenderTarget())) {
                Files.createDirectories(out.getParent());
                image.writeToFile(out);
            } catch (Exception e) {
                LOGGER.warn("[Aetherion framedump] {}", out, e);
            }
        }
        if (frame >= SETTLE_FRAMES + FRAMES * every) {
            if (walking()) {
                minecraft.options.keyUp.setDown(false);
                minecraft.options.keyDown.setDown(false);
                start = 0L;
            }
            viewIndex++;
            frame = 0;
            if (viewIndex >= VIEWS.size()) {
                done = true;
            }
        }
    }

    /** Puts the player on land 3 blocks from the nearest water surface, facing it. */
    private static void standByWater(Minecraft minecraft) {
        net.minecraft.client.multiplayer.ClientLevel level = minecraft.level;
        net.minecraft.core.BlockPos feet = minecraft.player.blockPosition();
        net.minecraft.core.BlockPos best = null;
        double bestDistance = Double.MAX_VALUE;
        for (int dx = -32; dx <= 32; dx++) {
            for (int dz = -32; dz <= 32; dz++) {
                int y = level.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.WORLD_SURFACE, feet.getX() + dx, feet.getZ() + dz) - 1;
                net.minecraft.core.BlockPos pos = new net.minecraft.core.BlockPos(feet.getX() + dx, y, feet.getZ() + dz);
                if (level.getFluidState(pos).is(net.minecraft.tags.FluidTags.WATER) && dx * dx + dz * dz < bestDistance) {
                    bestDistance = dx * dx + dz * dz;
                    best = pos;
                }
            }
        }
        if (best == null) {
            pinnedPos = minecraft.player.position();
            baseYaw = minecraft.player.getYRot();
            LOGGER.warn("[Aetherion framedump] no water within 32 blocks");
            return;
        }
        // Walk back from the water towards the player until there is land, then 3 more blocks.
        double dirX = feet.getX() - best.getX();
        double dirZ = feet.getZ() - best.getZ();
        double length = Math.max(1.0, Math.sqrt(dirX * dirX + dirZ * dirZ));
        dirX /= length;
        dirZ /= length;
        Vec3 stand = minecraft.player.position();
        for (int step = 1; step <= 40; step++) {
            int x = net.minecraft.util.Mth.floor(best.getX() + 0.5 + dirX * step);
            int z = net.minecraft.util.Mth.floor(best.getZ() + 0.5 + dirZ * step);
            int y = level.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING, x, z);
            if (!level.getFluidState(new net.minecraft.core.BlockPos(x, y - 1, z)).is(net.minecraft.tags.FluidTags.WATER)) {
                int x3 = net.minecraft.util.Mth.floor(best.getX() + 0.5 + dirX * (step + 1));
                int z3 = net.minecraft.util.Mth.floor(best.getZ() + 0.5 + dirZ * (step + 1));
                stand = new Vec3(x3 + 0.5, level.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING, x3, z3), z3 + 0.5);
                break;
            }
        }
        pinnedPos = stand;
        baseYaw = (float) (Math.toDegrees(Math.atan2(-(best.getX() + 0.5 - stand.x), best.getZ() + 0.5 - stand.z)));
        LOGGER.info("[Aetherion framedump] standing at {} facing water at {} (yaw {})", stand, best, baseYaw);
    }

    /** Returns true when finished. */
    boolean tick(Minecraft minecraft) {
        if (minecraft.player == null) {
            return true;
        }
        if (minecraft.screen != null) {
            minecraft.setScreen(null);
        }
        ticks++;
        if (!selected) {
            selected = true;
            minecraft.options.hideGui = false; // the hand is part of what is looked at
            minecraft.options.pauseOnLostFocus = false;
            ShaderPackManager.select(pack, message -> LOGGER.info("[Aetherion framedump] {}", message));
            net.minecraft.server.MinecraftServer server = minecraft.getSingleplayerServer();
            if (server != null) {
                server.execute(() -> {
                    // Noon, as in the user's recording (the sun overhead), and stopped.
                    server.getGameRules().getRule(net.minecraft.world.level.GameRules.RULE_DAYLIGHT).set(false, server);
                    server.overworld().setDayTime(6000L);
                });
            }
            return false;
        }
        if (viewIndex < 0) {
            if (ShaderPackManager.current() != null && ticks > 400) {
                standByWater(minecraft);
                frame = 0;
                viewIndex = 0;
            }
            return ticks > 2000;
        }
        if (done) {
            pinnedPos = null;
            minecraft.options.hideGui = false;
            ShaderPackManager.disable();
            LOGGER.info("[Aetherion framedump] done");
            return true;
        }
        return false;
    }
}
