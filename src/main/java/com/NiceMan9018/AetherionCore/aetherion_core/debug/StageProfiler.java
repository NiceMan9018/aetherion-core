package com.NiceMan9018.AetherionCore.aetherion_core.debug;

import com.NiceMan9018.AetherionCore.aetherion_core.chunk.TerrainRenderer;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.lwjgl.opengl.GL15C;
import org.lwjgl.opengl.GL33C;

/**
 * Phase 7.1: CPU time, GPU time and draw calls per render stage, for the scene profile. The stages
 * are vanilla's own {@code popPush} sections of {@code LevelRenderer.renderLevel} (sky, terrain,
 * entities, blockentities, particles, ...) plus "before level" (frame start to renderLevel: lightmap,
 * shadow pass), "after level" (renderLevel's end to the frame's end: hand, pack composite and final
 * passes, GUI) and "ticks and swap" (between frames). GPU times come from timestamp queries read
 * {@value #FRAMES_IN_FLIGHT} frames later. Render thread only; off unless the profile turns it on.
 */
public final class StageProfiler {
    private static final int FRAMES_IN_FLIGHT = 4;
    private static final int MAX_MARKS = 192;

    public static volatile boolean enabled;

    private static final List<String> names = new ArrayList<>();
    private static final Map<String, Integer> ids = new HashMap<>();
    private static long[] cpu = new long[16];
    private static long[] gpu = new long[16];
    private static long[] draws = new long[16];
    private static long frames;

    // The open stage.
    private static int current = -1;
    private static long cpuStart;
    private static long drawsStart;

    // GPU marks: per frame slot, the stage each timestamp closes.
    private static int[][] queries;
    private static final int[][] markStage = new int[FRAMES_IN_FLIGHT][MAX_MARKS];
    private static final int[] markCount = new int[FRAMES_IN_FLIGHT];
    private static int slot;
    private static boolean frameOpen;

    private StageProfiler() {
    }

    private static int id(String name) {
        Integer id = ids.get(name);
        if (id == null) {
            id = names.size();
            names.add(name);
            ids.put(name, id);
            if (id >= cpu.length) {
                cpu = java.util.Arrays.copyOf(cpu, cpu.length * 2);
                gpu = java.util.Arrays.copyOf(gpu, gpu.length * 2);
                draws = java.util.Arrays.copyOf(draws, draws.length * 2);
            }
        }
        return id;
    }

    // ---- a pack's first frames, step by step ----------------------------------------------------

    /** Windows restarts a graphics driver that is busy with one thing for two seconds. */
    private static final long TOO_LONG = 1_500;
    private static int framesToFollow;
    private static String followed = "";
    @javax.annotation.Nullable
    private static String followedStep;
    private static long followedSince;
    private static final StringBuilder STEPS = new StringBuilder();

    /**
     * Writes to the log how long the graphics card takes for each step of the next frames. It waits after each, so if the
     * driver gives up on one, the log says on which. Render thread.
     */
    public static void follow(String what, int frameCount) {
        followed = what;
        framesToFollow = frameCount;
        followedStep = "before";
        STEPS.setLength(0);
        org.lwjgl.opengl.GL11C.glFinish();
        followedSince = System.nanoTime();
    }

    private static void followStep(String next) {
        org.lwjgl.opengl.GL11C.glFinish();
        long now = System.nanoTime();
        long ms = (now - followedSince) / 1_000_000L;
        if (ms >= 1) {
            STEPS.append(STEPS.isEmpty() ? "" : ", ").append(followedStep).append(' ').append(ms);
        }
        if (ms >= TOO_LONG) {
            com.mojang.logging.LogUtils.getLogger().error("{}: the graphics card took {} ms for \"{}\"; the driver may have been restarted",
                    followed, ms, followedStep);
        }
        followedStep = next;
        followedSince = now;
    }

    private static void followFrame() {
        followStep("between frames");
        com.mojang.logging.LogUtils.getLogger().info("{}, one of the first frames, steps in ms: {}", followed, STEPS.isEmpty() ? "all below 1" : STEPS);
        STEPS.setLength(0);
        framesToFollow--;
    }

    /** Closes the open stage and opens {@code name}. */
    public static void stage(String name) {
        if (framesToFollow > 0) {
            followStep(name);
        }
        if (!enabled) {
            return;
        }
        long now = System.nanoTime();
        long drawn = FrameCounters.vanillaDraws;
        if (current >= 0) {
            cpu[current] += now - cpuStart;
            draws[current] += drawn - drawsStart;
            mark(current);
        } else {
            mark(-1);
        }
        current = id(name);
        cpuStart = now;
        drawsStart = drawn;
    }

    /** The open stage's name, or null (to return to it after a nested piece of work). */
    @javax.annotation.Nullable
    public static String currentStage() {
        return framesToFollow > 0 ? followedStep : enabled && current >= 0 ? names.get(current) : null;
    }

    private static void mark(int closing) {
        if (queries == null) {
            queries = new int[FRAMES_IN_FLIGHT][MAX_MARKS];
            for (int[] ring : queries) {
                GL15C.glGenQueries(ring);
            }
        }
        int n = markCount[slot];
        if (n < MAX_MARKS) {
            GL33C.glQueryCounter(queries[slot][n], GL33C.GL_TIMESTAMP);
            markStage[slot][n] = closing;
            markCount[slot] = n + 1;
        }
    }

    /** Frame start: closes "ticks and swap" and reads the GPU marks of the frame {@value #FRAMES_IN_FLIGHT} frames ago. */
    public static void frameStart() {
        if (!enabled) {
            return;
        }
        stage("before level");
        frameOpen = true;
    }

    /** Frame end: the frame's GPU marks are complete; the next slot is collected and reused. */
    public static void frameEnd() {
        if (framesToFollow > 0) {
            followFrame();
        }
        if (!enabled || !frameOpen) {
            return;
        }
        TerrainRenderer terrain = TerrainRenderer.primary();
        if (terrain != null && com.NiceMan9018.AetherionCore.aetherion_core.AetherionConfig.terrainRenderer) {
            draws[id("terrain")] += terrain.stats.regionDraws;
        }
        stage("ticks and swap");
        frames++;
        slot = (slot + 1) % FRAMES_IN_FLIGHT;
        collect(slot);
    }

    private static void collect(int s) {
        int n = markCount[s];
        long previous = -1;
        for (int i = 0; i < n; i++) {
            long time = GL33C.glGetQueryObjectui64(queries[s][i], GL15C.GL_QUERY_RESULT);
            int stage = markStage[s][i];
            if (previous >= 0 && stage >= 0) {
                gpu[stage] += time - previous;
            }
            previous = time;
        }
        markCount[s] = 0;
    }

    public static void reset() {
        if (queries != null) {
            for (int s = 0; s < FRAMES_IN_FLIGHT; s++) {
                markCount[s] = 0;
            }
        }
        java.util.Arrays.fill(cpu, 0L);
        java.util.Arrays.fill(gpu, 0L);
        java.util.Arrays.fill(draws, 0L);
        frames = 0;
        current = -1;
        objects.clear();
        objectDepth = 0;
        frameOpen = false;
    }

    /** One row per stage, in first-seen order: name, CPU ms, GPU ms, draw calls (per frame). */
    public static List<Row> rows() {
        List<Row> rows = new ArrayList<>();
        long n = Math.max(1, frames);
        for (int i = 0; i < names.size(); i++) {
            rows.add(new Row(names.get(i), cpu[i] / 1.0e6 / n, gpu[i] / 1.0e6 / n, (double) draws[i] / n));
        }
        return rows;
    }

    // Objects (entities, block entities) drawn inside a stage: CPU time and count per (stage, type).
    private static final Map<Integer, Map<Object, long[]>> objects = new HashMap<>();
    private static int objectDepth;
    private static long objectStart;

    /** Before an entity or block entity is drawn (nested calls count in the outer one). */
    public static void objectBegin() {
        if (enabled && objectDepth++ == 0) {
            objectStart = System.nanoTime();
        }
    }

    /** After it was drawn; {@code type} is its EntityType or BlockEntityType. */
    public static void objectEnd(Object type) {
        if (!enabled || objectDepth == 0) {
            return;
        }
        if (--objectDepth == 0 && current >= 0) {
            long[] totals = objects.computeIfAbsent(current, k -> new java.util.IdentityHashMap<>()).computeIfAbsent(type, k -> new long[2]);
            totals[0] += System.nanoTime() - objectStart;
            totals[1]++;
        }
    }

    /** Per stage that drew objects: "type count us/frame", most expensive first. */
    public static Map<String, List<String>> objectRows(java.util.function.Function<Object, String> typeNames) {
        Map<String, List<String>> out = new java.util.LinkedHashMap<>();
        long n = Math.max(1, frames);
        objects.forEach((stage, types) -> {
            List<Map.Entry<Object, long[]>> sorted = new ArrayList<>(types.entrySet());
            sorted.sort((a, b) -> Long.compare(b.getValue()[0], a.getValue()[0]));
            long sum = 0;
            List<String> lines = new ArrayList<>();
            for (Map.Entry<Object, long[]> entry : sorted) {
                sum += entry.getValue()[0];
                lines.add(String.format(java.util.Locale.ROOT, "%s x%.0f %.3f ms", typeNames.apply(entry.getKey()),
                        (double) entry.getValue()[1] / n, entry.getValue()[0] / 1.0e6 / n));
            }
            lines.add(0, String.format(java.util.Locale.ROOT, "drawing objects %.3f ms (the rest of the stage: sorting, culling, buffer flushes and draw calls)", sum / 1.0e6 / n));
            out.put(names.get(stage), lines);
        });
        return out;
    }

    public static long frames() {
        return frames;
    }

    public record Row(String stage, double cpuMs, double gpuMs, double draws) {
    }
}
