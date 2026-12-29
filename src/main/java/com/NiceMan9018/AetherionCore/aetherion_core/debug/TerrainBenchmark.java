package com.NiceMan9018.AetherionCore.aetherion_core.debug;

import com.NiceMan9018.AetherionCore.aetherion_core.AetherionConfig;
import com.NiceMan9018.AetherionCore.aetherion_core.Aetherion_core;
import com.NiceMan9018.AetherionCore.aetherion_core.chunk.TerrainRenderer;
import com.mojang.logging.LogUtils;
import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import javax.annotation.Nullable;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RenderFrameEvent;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL11C;
import org.slf4j.Logger;

/**
 * Frame-time benchmark (Phase 5, {@code -Pbenchmark[=<pack>]}): render distance 12, VSync off,
 * unlimited frame rate, at the self-test spot. Paths: vanilla, Aetherion on GL 3.3 and GL 4.5, and
 * with a pack ({@code run/shaderpacks}) on both GL paths (a pack always draws through Aetherion's
 * renderer). Per path, after chunk meshing, three camera motions: standing still, walking forward and
 * back at walking speed (4.3 blocks/s, view fixed), turning on the spot (90°/s). Per motion 100
 * warm-up and 600 measured frames. Reports average FPS and frame time, the 99th percentile and
 * maximum frame time, draw calls, GPU buffer bytes and spikes; frame times go to
 * {@code benchmark/<path>-<motion>.csv}.
 */
@EventBusSubscriber(modid = Aetherion_core.MODID, value = Dist.CLIENT)
final class TerrainBenchmark {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final int RENDER_DISTANCE = 12;
    private static final int WARMUP_FRAMES = 100;
    private static final int MEASURED_FRAMES = 600;
    /** Walking: 4.3 blocks/s at the middle of a ±4.1-block swing every 6 s; turning: 90° a second. */
    private static final double WALK_AMPLITUDE = 4.1;
    private static final double WALK_PERIOD_S = 6.0;
    private static final float TURN_DEGREES_PER_S = 90.0F;
    @Nullable
    private static final String PACK = System.getProperty("aetherion.benchmarkPack");
    private static final int MIN_SETTLE_TICKS = 60;
    private static final int SETTLE_TIMEOUT_TICKS = 2400;

    private record Path(String name, boolean aetherion, boolean compat, boolean pack) {
        @Override
        public String toString() {
            return name;
        }
    }

    private enum Motion { STILL, WALK, TURN }

    private enum Step { CONFIGURE, SETTLE, RUN, NEXT }

    private static volatile Motion motion = Motion.STILL;
    private static long motionStart;

    // Frame hooks (render thread).
    private static volatile boolean recording;
    /** Aetherion's terrain renderer draws in the path being measured. */
    private static volatile boolean aetherionPath;
    private static int warmupLeft;
    private static long lastFrameStart;
    private static long vanillaDrawsAtFrameStart;
    private static final long[] frameNanos = new long[MEASURED_FRAMES];
    private static final int[] drawCalls = new int[MEASURED_FRAMES];
    private static final int[] subDraws = new int[MEASURED_FRAMES];
    private static int recorded;
    @Nullable
    private static Vec3 pinnedPos;
    private static float pinnedYaw;
    private static float pinnedPitch;

    private final List<Path> paths = new ArrayList<>();
    private final List<String> rows = new ArrayList<>();
    private int pathIndex;
    private int motionIndex;
    private Step step = Step.CONFIGURE;
    private int ticks;
    private int idleTicks;
    private long buildsAtStart;

    // Restored at the end.
    private final boolean savedTerrain = AetherionConfig.terrainRenderer;
    private final boolean savedCompat = AetherionConfig.forceCompatBackend;
    private int savedRenderDistance;
    private boolean savedVsync;
    private int savedFramerateLimit;
    private boolean savedHideGui;
    private boolean savedPause;

    TerrainBenchmark() {
        boolean gl45 = GL.getCapabilities().OpenGL45;
        paths.add(new Path("vanilla", false, false, false));
        paths.add(new Path("gl33", true, true, false));
        if (gl45) {
            paths.add(new Path("gl45", true, false, false));
        }
        if (PACK != null) {
            paths.add(new Path("gl33+pack", true, true, true));
            if (gl45) {
                paths.add(new Path("gl45+pack", true, false, true));
            }
        }
    }

    @SubscribeEvent
    static void onFramePre(RenderFrameEvent.Pre event) {
        Minecraft minecraft = Minecraft.getInstance();
        pin(minecraft.player);
        if (!recording) {
            return;
        }
        long now = System.nanoTime();
        // The frame that just ended ran from lastFrameStart to now.
        if (lastFrameStart != 0) {
            if (warmupLeft > 0) {
                warmupLeft--;
            } else if (recorded < MEASURED_FRAMES) {
                TerrainRenderer terrain = aetherionPath ? TerrainRenderer.primary() : null;
                int aetherionCalls = terrain == null ? 0 : terrain.stats.regionDraws;
                frameNanos[recorded] = now - lastFrameStart;
                drawCalls[recorded] = (int) (FrameCounters.vanillaDraws - vanillaDrawsAtFrameStart) + aetherionCalls;
                subDraws[recorded] = terrain == null ? 0 : terrain.stats.commandsDrawn;
                recorded++;
            }
        }
        lastFrameStart = now;
        vanillaDrawsAtFrameStart = FrameCounters.vanillaDraws;
    }

    private static void pin(@Nullable LocalPlayer player) {
        if (pinnedPos == null || player == null) {
            return;
        }
        double t = motionStart == 0L ? 0.0 : (System.nanoTime() - motionStart) / 1.0e9;
        Vec3 pos = pinnedPos;
        float yaw = pinnedYaw;
        if (motion == Motion.WALK) {
            double along = WALK_AMPLITUDE * Math.sin(t * 2.0 * Math.PI / WALK_PERIOD_S);
            double radians = Math.toRadians(pinnedYaw);
            pos = pinnedPos.add(-Math.sin(radians) * along, 0.0, Math.cos(radians) * along);
        } else if (motion == Motion.TURN) {
            yaw = pinnedYaw + (float) (t * TURN_DEGREES_PER_S % 360.0);
        }
        player.setPos(pos);
        player.xo = player.xOld = pos.x;
        player.yo = player.yOld = pos.y;
        player.zo = player.zOld = pos.z;
        player.setDeltaMovement(Vec3.ZERO);
        player.setYRot(yaw);
        player.setXRot(pinnedPitch);
        player.yRotO = yaw;
        player.xRotO = pinnedPitch;
        player.setYHeadRot(yaw);
        player.yHeadRotO = yaw;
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
        Path path = paths.get(pathIndex);
        switch (step) {
            case CONFIGURE -> {
                if (pathIndex == 0) {
                    savedRenderDistance = minecraft.options.renderDistance().get();
                    savedVsync = minecraft.options.enableVsync().get();
                    savedFramerateLimit = minecraft.options.framerateLimit().get();
                    savedHideGui = minecraft.options.hideGui;
                    savedPause = minecraft.options.pauseOnLostFocus;
                    minecraft.options.renderDistance().set(RENDER_DISTANCE);
                    minecraft.options.enableVsync().set(false);
                    minecraft.getWindow().updateVsync(false);
                    minecraft.options.framerateLimit().set(260); // 260 = "Unlimited"
                    minecraft.getWindow().setFramerateLimit(260);
                    minecraft.options.hideGui = true;
                    minecraft.options.pauseOnLostFocus = false;
                    pinnedPos = minecraft.player.position();
                    pinnedYaw = minecraft.player.getYRot();
                    pinnedPitch = 8.0F;
                    LOGGER.info("[Aetherion benchmark] GPU {} / {}, OpenGL {}", GL11C.glGetString(GL11C.GL_VENDOR),
                            GL11C.glGetString(GL11C.GL_RENDERER), GL11C.glGetString(GL11C.GL_VERSION));
                }
                AetherionConfig.terrainRenderer = path.aetherion();
                aetherionPath = path.aetherion();
                AetherionConfig.forceCompatBackend = path.compat();
                motion = Motion.STILL;
                motionStart = 0L;
                if (path.pack() && com.NiceMan9018.AetherionCore.aetherion_core.shader.ShaderPackManager.current() == null
                        && com.NiceMan9018.AetherionCore.aetherion_core.nativepack.NativePacks.current() == null) {
                    com.NiceMan9018.AetherionCore.aetherion_core.shader.ShaderPackManager.select(PACK,
                            message -> LOGGER.info("[Aetherion benchmark] {}", message)); // reloads the renderer itself
                }
                minecraft.levelRenderer.allChanged();
                LOGGER.info("[Aetherion benchmark] {}: meshing at render distance {}", path, RENDER_DISTANCE);
                next(Step.SETTLE);
            }
            case SETTLE -> {
                TerrainRenderer terrain = path.aetherion() ? TerrainRenderer.primary() : null;
                boolean packReady = !path.pack() || terrain != null && (terrain.extendedVertices()
                        || com.NiceMan9018.AetherionCore.aetherion_core.nativepack.NativePacks.describe() != null);
                boolean idle = packReady && (!path.aetherion()
                        ? minecraft.levelRenderer.hasRenderedAllSections()
                        : terrain != null && terrain.isIdle() && terrain.pendingBuilds() == 0 && terrain.stats.builtTotal > 0);
                idleTicks = idle ? idleTicks + 1 : 0;
                if (ticks >= MIN_SETTLE_TICKS && idleTicks >= 40 || ticks > SETTLE_TIMEOUT_TICKS) {
                    if (!idle) {
                        LOGGER.warn("[Aetherion benchmark] {}: meshing not finished after {} ticks", path, ticks);
                    }
                    if (terrain != null) {
                        buildsAtStart = terrain.stats.builtTotal;
                    }
                    motionIndex = 0;
                    startMotion();
                    next(Step.RUN);
                }
            }
            case RUN -> {
                if (recorded >= MEASURED_FRAMES) {
                    recording = false;
                    report(minecraft, path);
                    if (++motionIndex < Motion.values().length) {
                        startMotion();
                        return false;
                    }
                    motion = Motion.STILL;
                    motionStart = 0L;
                    next(Step.NEXT);
                }
            }
            case NEXT -> {
                Path done = path;
                if (++pathIndex >= paths.size()) {
                    LOGGER.info("[Aetherion benchmark] RESULTS (render distance {}, VSync off, unlimited FPS, {} warm-up + {}"
                                    + " measured frames per motion; walk {} blocks/s, turn {} deg/s{}):", RENDER_DISTANCE, WARMUP_FRAMES,
                            MEASURED_FRAMES, String.format(Locale.ROOT, "%.1f", WALK_AMPLITUDE * 2.0 * Math.PI / WALK_PERIOD_S),
                            TURN_DEGREES_PER_S, PACK != null ? "; pack " + PACK : "");
                    LOGGER.info("[Aetherion benchmark]   path       motion  avg FPS  avg ms  p99 ms  max ms  draw calls (sub-draws)  GPU buffers MiB  spikes>2x median");
                    rows.forEach(row -> LOGGER.info("[Aetherion benchmark]   {}", row));
                    restore(minecraft);
                    return true;
                }
                if (done.pack() && !paths.get(pathIndex).pack()) {
                    com.NiceMan9018.AetherionCore.aetherion_core.shader.ShaderPackManager.disable();
                }
                next(Step.CONFIGURE);
            }
        }
        return false;
    }

    private void startMotion() {
        motion = Motion.values()[motionIndex];
        motionStart = System.nanoTime();
        recorded = 0;
        warmupLeft = WARMUP_FRAMES;
        lastFrameStart = 0;
        recording = true;
    }

    private void report(Minecraft minecraft, Path path) {
        long[] sorted = Arrays.copyOf(frameNanos, MEASURED_FRAMES);
        Arrays.sort(sorted);
        double totalMs = 0;
        for (long n : frameNanos) {
            totalMs += n / 1.0e6;
        }
        double avgMs = totalMs / MEASURED_FRAMES;
        double fps = MEASURED_FRAMES / (totalMs / 1000.0);
        double median = sorted[MEASURED_FRAMES / 2] / 1.0e6;
        double p99 = sorted[(int) Math.ceil(0.99 * MEASURED_FRAMES) - 1] / 1.0e6;
        double max = sorted[MEASURED_FRAMES - 1] / 1.0e6;
        double calls = Arrays.stream(drawCalls).average().orElse(0);
        double subs = Arrays.stream(subDraws).average().orElse(0);
        List<String> spikes = new ArrayList<>();
        for (int i = 0; i < MEASURED_FRAMES; i++) {
            double ms = frameNanos[i] / 1.0e6;
            if (ms > 2 * median) {
                spikes.add(String.format(Locale.ROOT, "#%d %.1f", i, ms));
            }
        }
        TerrainRenderer terrain = path.aetherion() ? TerrainRenderer.primary() : null;
        double vanillaMiB = FrameCounters.vanillaBufferBytes / 1048576.0;
        double arenaUsed = terrain == null ? 0 : terrain.arenaUsedBytes() / 1048576.0;
        double arenaCapacity = terrain == null ? 0 : terrain.arenaCapacityBytes() / 1048576.0;
        long builds = terrain == null ? 0 : terrain.stats.builtTotal - buildsAtStart;
        String buffers = terrain == null
                ? String.format(Locale.ROOT, "%.1f (vanilla)", vanillaMiB)
                : String.format(Locale.ROOT, "%.1f arena used / %.1f allocated + %.1f vanilla", arenaUsed, arenaCapacity, vanillaMiB);
        String row = String.format(Locale.ROOT, "%-10s %-6s %8.1f %7.2f %7.2f %7.2f  %6.0f (%s)  %s  %d %s%s",
                path, motion.name().toLowerCase(Locale.ROOT), fps, avgMs, p99, max, calls, terrain == null ? "-" : String.format(Locale.ROOT, "%.0f", subs), buffers,
                spikes.size(), spikes.size() > 8 ? spikes.subList(0, 8) + "..." : spikes,
                builds > 0 ? String.format(Locale.ROOT, "  [%d section builds during the run]", builds) : "");
        rows.add(row);
        LOGGER.info("[Aetherion benchmark] {}: {} ({})", path, row,
                terrain != null ? terrain.statistics() : minecraft.levelRenderer.getSectionStatistics());
        writeCsv(minecraft, path.name() + "-" + motion.name().toLowerCase(Locale.ROOT));
        if (terrain != null) {
            java.util.Map<String, Integer> types = new java.util.TreeMap<>();
            int total = 0;
            for (net.minecraft.world.entity.Entity entity : minecraft.level.entitiesForRendering()) {
                total++;
                if (terrain.occludedEntityIds.contains(entity.getId())) {
                    types.merge(entity.getType().toShortString(), 1, Integer::sum);
                }
            }
            LOGGER.info("[Aetherion benchmark] {} {}: {} entities in the level, {} occluded last frame: {}", path,
                    motion.name().toLowerCase(Locale.ROOT), total, terrain.stats.entitiesOccluded, types);
        }
        if (motion == Motion.STILL) {
            net.minecraft.client.Screenshot.grab(minecraft.gameDirectory, "benchmark-" + path.name() + ".png",
                    minecraft.getMainRenderTarget(), message -> {
                    });
        }
    }

    private static void writeCsv(Minecraft minecraft, String name) {
        StringBuilder csv = new StringBuilder("frame,ms,draw_calls,sub_draws\n");
        for (int i = 0; i < MEASURED_FRAMES; i++) {
            csv.append(i).append(',').append(String.format(Locale.ROOT, "%.3f", frameNanos[i] / 1.0e6)).append(',')
                    .append(drawCalls[i]).append(',').append(subDraws[i]).append('\n');
        }
        java.nio.file.Path out = minecraft.gameDirectory.toPath().resolve("benchmark").resolve(name + ".csv");
        try {
            Files.createDirectories(out.getParent());
            Files.writeString(out, csv);
        } catch (IOException e) {
            LOGGER.warn("[Aetherion benchmark] could not write {}", out, e);
        }
    }

    private void next(Step next) {
        step = next;
        ticks = 0;
        idleTicks = 0;
    }

    private void restore(Minecraft minecraft) {
        pinnedPos = null;
        if (PACK != null) {
            com.NiceMan9018.AetherionCore.aetherion_core.shader.ShaderPackManager.disable();
        }
        AetherionConfig.terrainRenderer = savedTerrain;
        AetherionConfig.forceCompatBackend = savedCompat;
        minecraft.options.renderDistance().set(savedRenderDistance);
        minecraft.options.enableVsync().set(savedVsync);
        minecraft.options.framerateLimit().set(savedFramerateLimit);
        minecraft.options.hideGui = savedHideGui;
        minecraft.options.pauseOnLostFocus = savedPause;
        minecraft.levelRenderer.allChanged();
    }
}
