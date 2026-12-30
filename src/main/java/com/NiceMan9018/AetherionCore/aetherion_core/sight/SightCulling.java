package com.NiceMan9018.AetherionCore.aetherion_core.sight;

import com.mojang.logging.LogUtils;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.slf4j.Logger;

/**
 * Leaves out entities and block entities behind walls in sections that are themselves in view. Those the frame asks
 * about are looked at on a thread of its own ({@link SightLines}), so an answer is a frame or two old. Only a fresh one
 * hides anything: after a jump of the camera or of the thing, once a wall opens, or when the worker falls behind, it is drawn.
 */
public final class SightCulling {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final int FRESH_FRAMES = 3;
    private static final long FRESH_NANOS = 100_000_000L;
    private static final double MOVED = 0.35;
    /** Hidden this many answers in a row before it goes, so nothing flickers at the edge of a gap. */
    private static final int TIMES = 2;
    private static ExecutorService worker;

    /** Where and when a set of answers is from. */
    private record View(double x, double y, double z, long frame, long nanos, int gridVersion, int opened) {
        boolean near(double x, double y, double z, double distance) {
            double dx = x - this.x, dy = y - this.y, dz = z - this.z;
            return dx * dx + dy * dy + dz * dz <= distance * distance;
        }
    }

    /** Of one thing. */
    public static final class State {
        private long asked = -1L;
        private double minX, minY, minZ, maxX, maxY, maxZ;
        // The last answer, and the box it is about.
        private SightCulling from;
        private View view;
        private double seenMinX, seenMinY, seenMinZ, seenMaxX, seenMaxY, seenMaxZ;
        private int hidden;
        private int hint;

        private boolean boxSame() {
            return minX == seenMinX && minY == seenMinY && minZ == seenMinZ && maxX == seenMaxX && maxY == seenMaxY && maxZ == seenMaxZ;
        }

        private boolean boxNear() {
            return Math.abs(minX - seenMinX) <= MOVED && Math.abs(minY - seenMinY) <= MOVED && Math.abs(minZ - seenMinZ) <= MOVED
                    && Math.abs(maxX - seenMaxX) <= MOVED && Math.abs(maxY - seenMaxY) <= MOVED && Math.abs(maxZ - seenMaxZ) <= MOVED;
        }

        private void answer(SightCulling from, View view, int point, double[] boxes, int at) {
            if (this.from != from) {
                hidden = 0; // from another world's view
            }
            this.from = from;
            this.view = view;
            hidden = point == SightLines.HIDDEN ? Math.min(hidden + 1, TIMES) : 0;
            hint = point == SightLines.HIDDEN ? hint : point;
            seenMinX = boxes[at];
            seenMinY = boxes[at + 1];
            seenMinZ = boxes[at + 2];
            seenMaxX = boxes[at + 3];
            seenMaxY = boxes[at + 4];
            seenMaxZ = boxes[at + 5];
        }
    }

    private static final class Job implements Runnable {
        final SightGrid grid;
        final View view;
        final State[] states;
        final double[] boxes;
        final int[] points;
        int count;
        volatile boolean done;

        Job(SightGrid grid, View view, int most) {
            this.grid = grid;
            this.view = view;
            states = new State[most];
            boxes = new double[most * 6];
            points = new int[most];
        }

        void add(State s) {
            int at = count * 6;
            boxes[at] = s.minX;
            boxes[at + 1] = s.minY;
            boxes[at + 2] = s.minZ;
            boxes[at + 3] = s.maxX;
            boxes[at + 4] = s.maxY;
            boxes[at + 5] = s.maxZ;
            points[count] = s.hint;
            states[count++] = s;
        }

        @Override
        public void run() {
            int i = 0;
            try {
                for (; i < count; i++) {
                    int at = i * 6;
                    points[i] = SightLines.test(grid, view.x, view.y, view.z, boxes[at], boxes[at + 1], boxes[at + 2],
                            boxes[at + 3], boxes[at + 4], boxes[at + 5], points[i]);
                }
            } catch (Throwable t) {
                LOGGER.error("Sight lines failed; what is left of this frame's is drawn", t);
                java.util.Arrays.fill(points, i, count, 0);
            }
            done = true;
        }
    }

    private final ObjectArrayList<State> asked = new ObjectArrayList<>();
    private SightGrid grid;
    private Job running;
    private long frame;
    private long now;
    private boolean on;
    private double eyeX, eyeY, eyeZ;

    /** For the self-test: lines are traced for this many things in the last job. */
    public int lastJob;

    /** Once a frame, before anything is asked. */
    public void beginFrame(SightGrid grid, double x, double y, double z, boolean allowed) {
        frame++;
        now = System.nanoTime();
        eyeX = x;
        eyeY = y;
        eyeZ = z;
        if (running != null && running.done) {
            for (int i = 0; i < running.count; i++) {
                if (running.grid == grid) {
                    running.states[i].answer(this, running.view, running.points[i], running.boxes, i * 6);
                }
            }
            running = null;
        }
        this.grid = grid;
        // With the eye in a block every line would be let out of it, or none.
        on = allowed && !grid.opaqueAt((int) Math.floor(x), (int) Math.floor(y), (int) Math.floor(z));
        if (on && running == null && !asked.isEmpty()) {
            submit();
        }
        asked.clear();
    }

    private void submit() {
        View view = new View(eyeX, eyeY, eyeZ, frame, now, grid.version(), grid.opened());
        Job job = new Job(grid, view, asked.size());
        for (int i = 0, n = asked.size(); i < n; i++) {
            State s = asked.get(i);
            if (s.from == this && s.view.gridVersion == view.gridVersion && s.view.near(eyeX, eyeY, eyeZ, 0.0) && s.boxSame()) {
                s.view = view; // nothing changed, so neither has the answer
                s.hidden = s.hidden > 0 ? TIMES : 0;
            } else {
                job.add(s);
            }
        }
        lastJob = job.count;
        if (job.count == 0) {
            return;
        }
        if (worker == null) {
            worker = Executors.newSingleThreadExecutor(task -> {
                Thread thread = new Thread(task, "Aetherion Sight Worker");
                thread.setDaemon(true);
                thread.setPriority(Thread.NORM_PRIORITY - 1);
                return thread;
            });
        }
        running = job;
        worker.execute(job);
    }

    /** Whether walls hide the thing in this box. Also has it looked at for the next frames. */
    public boolean hidden(SightTarget target, double minX, double minY, double minZ, double maxX, double maxY, double maxZ) {
        if (!on || !(maxX - minX <= SightLines.MAX_SIZE && maxY - minY <= SightLines.MAX_SIZE && maxZ - minZ <= SightLines.MAX_SIZE)) {
            return false;
        }
        State s = target.aetherion$sight();
        if (s == null) {
            target.aetherion$setSight(s = new State());
        }
        s.minX = minX;
        s.minY = minY;
        s.minZ = minZ;
        s.maxX = maxX;
        s.maxY = maxY;
        s.maxZ = maxZ;
        if (s.asked != frame || s.from != this) {
            s.asked = frame;
            asked.add(s);
        }
        // A wall that is gone hides nothing, not even for the frame or two until the next answer.
        return s.hidden >= TIMES && s.from == this && s.view.opened == grid.opened() && (frame - s.view.frame <= FRESH_FRAMES || now - s.view.nanos <= FRESH_NANOS)
                && s.view.near(eyeX, eyeY, eyeZ, MOVED) && s.boxNear();
    }
}
