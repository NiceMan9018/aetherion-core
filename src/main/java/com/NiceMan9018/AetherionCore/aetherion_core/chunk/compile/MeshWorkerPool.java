package com.NiceMan9018.AetherionCore.aetherion_core.chunk.compile;

import com.NiceMan9018.AetherionCore.aetherion_core.chunk.result.MeshResult;
import com.mojang.logging.LogUtils;
import java.util.concurrent.LinkedBlockingDeque;
import java.util.concurrent.atomic.AtomicInteger;
import org.slf4j.Logger;

/**
 * Worker threads that mesh sections, shared by every world being rendered. Tasks are taken in the
 * order the render thread queued them (nearest visible first); urgent ones (a block the player just
 * changed) jump the queue.
 */
public final class MeshWorkerPool {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final int MAX_LOGGED_FAILURES = 10;
    private static MeshWorkerPool instance;

    private final LinkedBlockingDeque<BuildTask> queue = new LinkedBlockingDeque<>();
    private final Thread[] threads;
    private final AtomicInteger failures = new AtomicInteger();
    private volatile boolean running = true;

    private MeshWorkerPool(int count) {
        threads = new Thread[count];
        for (int i = 0; i < count; i++) {
            Thread thread = new Thread(this::run, "Aetherion Mesh Worker " + (i + 1));
            thread.setDaemon(true);
            thread.setPriority(Math.max(Thread.MIN_PRIORITY, Thread.NORM_PRIORITY - 2));
            threads[i] = thread;
            thread.start();
        }
        LOGGER.info("Started {} chunk mesh worker threads", count);
    }

    /** The shared pool, restarted if the configured thread count changed. Render thread only. */
    public static MeshWorkerPool get(int configured) {
        int count = configured > 0 ? configured : defaultThreads();
        if (instance == null || instance.threads.length != count) {
            if (instance != null) {
                instance.shutdown();
            }
            instance = new MeshWorkerPool(count);
        }
        return instance;
    }

    public static int defaultThreads() {
        return Math.max(1, Math.min(Runtime.getRuntime().availableProcessors() - 2, 8));
    }

    public int threadCount() {
        return threads.length;
    }

    public int queued() {
        return queue.size();
    }

    public void submit(BuildTask task, boolean urgent) {
        if (urgent) {
            queue.addFirst(task);
        } else {
            queue.addLast(task);
        }
    }

    private void run() {
        SectionMesher mesher = new SectionMesher();
        try {
            while (running) {
                BuildTask task;
                try {
                    task = queue.take();
                } catch (InterruptedException e) {
                    break;
                }
                try {
                    if (!task.isStale()) {
                        MeshResult result;
                        try {
                            result = mesher.mesh(task);
                        } catch (Throwable t) {
                            if (failures.incrementAndGet() <= MAX_LOGGED_FAILURES) {
                                LOGGER.error("Failed to mesh section {} {} {}; it will render empty",
                                        task.section().x, task.section().y, task.section().z, t);
                            }
                            result = new MeshResult(task.section(), task.version());
                        }
                        task.target().accept(result);
                    }
                } finally {
                    task.target().taskFinished();
                }
            }
        } finally {
            mesher.free();
        }
    }

    private void shutdown() {
        running = false;
        for (Thread thread : threads) {
            thread.interrupt();
        }
        BuildTask task;
        while ((task = queue.poll()) != null) {
            task.target().taskFinished();
        }
    }
}
