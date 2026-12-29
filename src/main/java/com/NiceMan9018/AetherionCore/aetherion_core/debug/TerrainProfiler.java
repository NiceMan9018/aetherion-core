package com.NiceMan9018.AetherionCore.aetherion_core.debug;

import java.util.Locale;
import org.lwjgl.opengl.GL15C;
import org.lwjgl.opengl.GL33C;

/**
 * Self-test profiler: CPU time per terrain stage (vanilla's and Aetherion's) and GPU time of the
 * terrain layer draws, measured with timer queries. Off unless the self-test turns it on; when off,
 * every call is a single static boolean check.
 */
public final class TerrainProfiler {
    public enum Stage { FRAME, SETUP, COMPILE, LAYERS, BLOCK_ENTITIES, UPLOAD, GRAPH, CULL, SCHEDULE, RESORT, COMMANDS, SEND }

    private static final Stage[] STAGES = Stage.values();
    private static final int QUERY_RING = 64;

    public static volatile boolean enabled;

    private static final long[] totals = new long[STAGES.length];
    /** The same for frames that took over {@link #SLOW_NANOS} from start to start: what makes them slow? */
    private static final long SLOW_NANOS = 10_000_000L;
    private static final long[] slowTotals = new long[STAGES.length];
    private static final long[] before = new long[STAGES.length];
    private static long slowFrames;
    private static long slowNanos;
    private static long lastFrame;
    private static final long[] starts = new long[STAGES.length];
    private static long frames;
    /** Water and glass sections sorted again, and draw commands made. */
    private static long resorts;
    private static long commands;

    private static int[] queries;
    private static final boolean[] pending = new boolean[QUERY_RING];
    private static int nextQuery;
    private static boolean queryOpen;
    private static long gpuNanos;

    private TerrainProfiler() {
    }

    public static void begin(Stage stage) {
        if (enabled) {
            if (stage == Stage.FRAME) {
                frameStart();
            }
            starts[stage.ordinal()] = System.nanoTime();
        }
    }

    private static void frameStart() {
        long now = System.nanoTime();
        if (lastFrame != 0L && now - lastFrame > SLOW_NANOS) {
            slowFrames++;
            slowNanos += now - lastFrame;
            for (int i = 0; i < totals.length; i++) {
                slowTotals[i] += totals[i] - before[i];
            }
        }
        System.arraycopy(totals, 0, before, 0, totals.length);
        lastFrame = now;
    }

    public static void end(Stage stage) {
        if (enabled) {
            totals[stage.ordinal()] += System.nanoTime() - starts[stage.ordinal()];
        }
    }

    public static void count(int resorted, int commandsMade) {
        if (enabled) {
            resorts += resorted;
            commands += commandsMade;
        }
    }

    public static void frameEnd() {
        if (enabled) {
            frames++;
            collectGpu(false);
        }
    }

    /** Starts timing one terrain layer draw on the GPU. */
    public static void gpuBegin() {
        if (!enabled || queryOpen) {
            return;
        }
        if (queries == null) {
            queries = new int[QUERY_RING];
            GL15C.glGenQueries(queries);
        }
        int slot = nextQuery;
        if (pending[slot]) {
            collect(slot, true); // ring wrapped: wait for the oldest result
        }
        GL15C.glBeginQuery(GL33C.GL_TIME_ELAPSED, queries[slot]);
        queryOpen = true;
    }

    public static void gpuEnd() {
        if (!enabled || !queryOpen) {
            return;
        }
        GL15C.glEndQuery(GL33C.GL_TIME_ELAPSED);
        pending[nextQuery] = true;
        nextQuery = (nextQuery + 1) % QUERY_RING;
        queryOpen = false;
    }

    private static void collectGpu(boolean wait) {
        for (int i = 0; i < QUERY_RING; i++) {
            if (pending[i]) {
                collect(i, wait);
            }
        }
    }

    private static void collect(int slot, boolean wait) {
        if (!wait && GL15C.glGetQueryObjecti(queries[slot], GL15C.GL_QUERY_RESULT_AVAILABLE) == 0) {
            return;
        }
        gpuNanos += GL33C.glGetQueryObjectui64(queries[slot], GL15C.GL_QUERY_RESULT);
        pending[slot] = false;
    }

    public static void reset() {
        if (queries != null) {
            collectGpu(true);
        }
        java.util.Arrays.fill(totals, 0L);
        java.util.Arrays.fill(slowTotals, 0L);
        java.util.Arrays.fill(before, 0L);
        slowFrames = 0;
        slowNanos = 0;
        lastFrame = 0L;
        frames = 0;
        resorts = 0;
        commands = 0;
        gpuNanos = 0;
    }

    /** Per-frame averages in microseconds since the last reset. */
    public static String report() {
        if (queries != null) {
            collectGpu(true);
        }
        long n = Math.max(1, frames);
        StringBuilder out = new StringBuilder(String.format(Locale.ROOT, "per frame (us, %d frames): terrain GPU %.0f", frames, gpuNanos / 1000.0 / n));
        for (Stage stage : STAGES) {
            long total = totals[stage.ordinal()];
            if (total > 0) {
                out.append(String.format(Locale.ROOT, ", %s %.0f", stage.name().toLowerCase(Locale.ROOT), total / 1000.0 / n));
            }
        }
        out.append(String.format(Locale.ROOT, "; %.1f sorted again, %.0f commands", (double) resorts / n, (double) commands / n));
        if (slowFrames > 0) {
            out.append(String.format(Locale.ROOT, "; %d slow frames of %.0f", slowFrames, slowNanos / 1000.0 / slowFrames));
            for (Stage stage : STAGES) {
                if (slowTotals[stage.ordinal()] > 0) {
                    out.append(String.format(Locale.ROOT, ", %s %.0f", stage.name().toLowerCase(Locale.ROOT), slowTotals[stage.ordinal()] / 1000.0 / slowFrames));
                }
            }
        }
        return out.toString();
    }
}
