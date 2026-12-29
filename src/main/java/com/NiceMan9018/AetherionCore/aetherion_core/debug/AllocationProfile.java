package com.NiceMan9018.AetherionCore.aetherion_core.debug;

import com.NiceMan9018.AetherionCore.aetherion_core.AetherionConfig;
import com.NiceMan9018.AetherionCore.aetherion_core.Aetherion_core;
import com.NiceMan9018.AetherionCore.aetherion_core.chunk.TerrainRenderer;
import com.NiceMan9018.AetherionCore.aetherion_core.shader.ShaderPackManager;
import com.mojang.logging.LogUtils;
import java.lang.management.GarbageCollectorMXBean;
import java.lang.management.ManagementFactory;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import javax.annotation.Nullable;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RenderFrameEvent;
import org.slf4j.Logger;

/**
 * Phase 5.3: where the allocation rate comes from ({@code -PallocProfile[=<pack>]}). Same locked
 * view and settings as {@link TerrainBenchmark}. Per path (vanilla, Aetherion, and Aetherion under
 * the named pack from the shaderpacks folder): meshing finished, 3 s warm-up, then a still phase
 * and a turning phase (30°/s) of {@value #PHASE_SECONDS} s each. Measured:
 * <ul>
 * <li>bytes allocated per thread group (render thread, integrated server, other) from the JVM's
 * per-thread counters: exact, as MB/s and KB per frame;</li>
 * <li>garbage collections and their time;</li>
 * <li>a JFR allocation sample ({@code jdk.ObjectAllocationSample}), attributed by the first
 * non-library frame: Aetherion's own code, or vanilla/other code (split into "called from an
 * Aetherion hook" and the rest). Top sites of each go to the log; the recordings stay in
 * {@code alloc/}.</li>
 * </ul>
 */
@EventBusSubscriber(modid = Aetherion_core.MODID, value = Dist.CLIENT)
final class AllocationProfile {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final int RENDER_DISTANCE = 12;
    private static final int PHASE_SECONDS = 15;
    private static final int WARMUP_SECONDS = 3;
    private static final float TURN_DEGREES_PER_SECOND = 30.0F;
    private static final int SETTLE_TIMEOUT_TICKS = 2400;

    private record Path(String name, boolean aetherion, @Nullable String pack) {
    }

    private enum Step { CONFIGURE, WAIT_PACK, SETTLE, WARMUP, STILL, TURN, NEXT }

    // Frame hooks (render thread).
    @Nullable
    private static Vec3 pinnedPos;
    private static float baseYaw;
    private static volatile boolean turning;
    private static long turnStart;
    private static volatile long frames;

    private final List<Path> paths = new ArrayList<>();
    private final List<String> rows = new ArrayList<>();
    private int pathIndex;
    private Step step = Step.CONFIGURE;
    private int ticks;
    private int idleTicks;
    private long phaseStart;
    private long framesAtStart;
    private Map<Long, Long> bytesAtStart = Map.of();
    private long gcCountAtStart;
    private long gcMillisAtStart;
    @Nullable
    private Object recording; // jdk.jfr.Recording, kept as Object so a JVM without JFR still runs the counters

    private final boolean savedTerrain = AetherionConfig.terrainRenderer;
    private int savedRenderDistance;
    private boolean savedVsync;
    private int savedFramerateLimit;
    private boolean savedHideGui;
    private boolean savedPause;

    AllocationProfile(String pack) {
        paths.add(new Path("vanilla", false, null));
        paths.add(new Path("aetherion", true, null));
        if (!pack.isBlank()) {
            paths.add(new Path("aetherion+pack", true, pack));
        }
    }

    @SubscribeEvent
    static void onFramePre(RenderFrameEvent.Pre event) {
        frames++;
        LocalPlayer player = Minecraft.getInstance().player;
        if (pinnedPos == null || player == null) {
            return;
        }
        float yaw = turning ? baseYaw + TURN_DEGREES_PER_SECOND * (System.nanoTime() - turnStart) / 1.0e9F : baseYaw;
        player.setPos(pinnedPos);
        player.xo = player.xOld = pinnedPos.x;
        player.yo = player.yOld = pinnedPos.y;
        player.zo = player.zOld = pinnedPos.z;
        player.setDeltaMovement(Vec3.ZERO);
        player.setYRot(yaw);
        player.setXRot(8.0F);
        player.yRotO = yaw;
        player.xRotO = 8.0F;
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
                    minecraft.options.framerateLimit().set(260);
                    minecraft.getWindow().setFramerateLimit(260);
                    minecraft.options.hideGui = true;
                    minecraft.options.pauseOnLostFocus = false;
                    pinnedPos = minecraft.player.position();
                    baseYaw = minecraft.player.getYRot();
                }
                AetherionConfig.terrainRenderer = path.aetherion();
                if (path.pack() != null) {
                    ShaderPackManager.select(path.pack(), message -> LOGGER.info("[Aetherion alloc] {}", message));
                    next(Step.WAIT_PACK);
                } else {
                    minecraft.levelRenderer.allChanged();
                    next(Step.SETTLE);
                }
                LOGGER.info("[Aetherion alloc] {}: meshing at render distance {}", path.name(), RENDER_DISTANCE);
            }
            case WAIT_PACK -> {
                if (ShaderPackManager.current() != null) {
                    next(Step.SETTLE); // selecting a pack that draws the world rebuilds the chunks itself
                } else if (ticks > 600) {
                    LOGGER.warn("[Aetherion alloc] {}: pack {} not loaded within 600 ticks", path.name(), path.pack());
                    next(Step.NEXT);
                }
            }
            case SETTLE -> {
                TerrainRenderer terrain = path.aetherion() ? TerrainRenderer.primary() : null;
                boolean idle = path.aetherion()
                        ? terrain != null && terrain.isIdle() && terrain.pendingBuilds() == 0 && terrain.stats.builtTotal > 0
                        : minecraft.levelRenderer.hasRenderedAllSections();
                idleTicks = idle ? idleTicks + 1 : 0;
                if (ticks >= 60 && idleTicks >= 40 || ticks > SETTLE_TIMEOUT_TICKS) {
                    next(Step.WARMUP);
                }
            }
            case WARMUP -> {
                if (ticks >= WARMUP_SECONDS * 20) {
                    begin();
                    next(Step.STILL);
                }
            }
            case STILL -> {
                if (System.nanoTime() - phaseStart >= PHASE_SECONDS * 1_000_000_000L) {
                    end(minecraft, path, "still");
                    turnStart = System.nanoTime();
                    turning = true;
                    begin();
                    next(Step.TURN);
                }
            }
            case TURN -> {
                if (System.nanoTime() - phaseStart >= PHASE_SECONDS * 1_000_000_000L) {
                    end(minecraft, path, "turning");
                    turning = false;
                    if (path.pack() != null) {
                        ShaderPackManager.disable();
                    }
                    next(Step.NEXT);
                }
            }
            case NEXT -> {
                if (++pathIndex >= paths.size()) {
                    LOGGER.info("[Aetherion alloc] RESULTS (locked view, render distance {}, VSync off, unlimited FPS, {} s per phase):",
                            RENDER_DISTANCE, PHASE_SECONDS);
                    LOGGER.info("[Aetherion alloc]   path / phase            FPS   total MB/s  KB/frame   render  server  other MB/s   GCs (ms)   sampled: Aetherion code / vanilla called from Aetherion hooks / other vanilla");
                    rows.forEach(row -> LOGGER.info("[Aetherion alloc]   {}", row));
                    restore(minecraft);
                    return true;
                }
                next(Step.CONFIGURE);
            }
        }
        return false;
    }

    // ------------------------------------------------------------------ measurement

    private void begin() {
        phaseStart = System.nanoTime();
        framesAtStart = frames;
        bytesAtStart = threadBytes();
        long[] gc = gc();
        gcCountAtStart = gc[0];
        gcMillisAtStart = gc[1];
        recording = Jfr.start();
    }

    private void end(Minecraft minecraft, Path path, String phase) {
        double seconds = (System.nanoTime() - phaseStart) / 1.0e9;
        long frameCount = frames - framesAtStart;
        Map<Long, Long> now = threadBytes();
        Map<String, Long> groups = new LinkedHashMap<>();
        groups.put("render", 0L);
        groups.put("server", 0L);
        groups.put("other", 0L);
        Map<Long, String> names = threadNames();
        long total = 0;
        for (Map.Entry<Long, Long> entry : now.entrySet()) {
            long before = bytesAtStart.getOrDefault(entry.getKey(), 0L);
            long delta = Math.max(0, entry.getValue() - before);
            total += delta;
            String name = names.getOrDefault(entry.getKey(), "");
            String group = name.equals("Render thread") ? "render" : name.equals("Server thread") ? "server" : "other";
            groups.merge(group, delta, Long::sum);
        }
        long[] gc = gc();
        double mb = 1024.0 * 1024.0;
        String sampled = "(JFR unavailable)";
        if (recording != null) {
            java.nio.file.Path file = minecraft.gameDirectory.toPath().resolve("alloc").resolve(path.name() + "-" + phase + ".jfr");
            Jfr.Attribution attribution = Jfr.stop(recording, file);
            recording = null;
            if (attribution != null) {
                double sum = Math.max(1, attribution.aetherion + attribution.viaHooks + attribution.other);
                sampled = String.format(Locale.ROOT, "%.0f%% / %.0f%% / %.0f%%", 100 * attribution.aetherion / sum,
                        100 * attribution.viaHooks / sum, 100 * attribution.other / sum);
                LOGGER.info("[Aetherion alloc] {} {}: top Aetherion sites {}", path.name(), phase, attribution.top(attribution.aetherionSites));
                LOGGER.info("[Aetherion alloc] {} {}: top vanilla sites called from Aetherion hooks {}", path.name(), phase,
                        attribution.top(attribution.viaHookSites));
                LOGGER.info("[Aetherion alloc] {} {}: top other sites {}", path.name(), phase, attribution.top(attribution.otherSites));
            }
        }
        String row = String.format(Locale.ROOT, "%-15s %-8s %6.0f  %8.1f  %8.1f   %6.1f  %6.1f  %6.1f   %3d (%d)   %s",
                path.name(), phase, frameCount / seconds, total / mb / seconds, total / 1024.0 / Math.max(1, frameCount),
                groups.get("render") / mb / seconds, groups.get("server") / mb / seconds, groups.get("other") / mb / seconds,
                gc[0] - gcCountAtStart, gc[1] - gcMillisAtStart, sampled);
        rows.add(row);
        LOGGER.info("[Aetherion alloc] {}", row);
    }

    private static Map<Long, Long> threadBytes() {
        var bean = (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();
        long[] ids = bean.getAllThreadIds();
        long[] bytes = bean.getThreadAllocatedBytes(ids);
        Map<Long, Long> out = new HashMap<>();
        for (int i = 0; i < ids.length; i++) {
            if (bytes[i] >= 0) {
                out.put(ids[i], bytes[i]);
            }
        }
        return out;
    }

    private static Map<Long, String> threadNames() {
        Map<Long, String> out = new HashMap<>();
        for (Thread thread : Thread.getAllStackTraces().keySet()) {
            out.put(thread.threadId(), thread.getName());
        }
        return out;
    }

    private static long[] gc() {
        long count = 0;
        long millis = 0;
        for (GarbageCollectorMXBean bean : ManagementFactory.getGarbageCollectorMXBeans()) {
            count += Math.max(0, bean.getCollectionCount());
            millis += Math.max(0, bean.getCollectionTime());
        }
        return new long[]{count, millis};
    }

    private void next(Step next) {
        step = next;
        ticks = 0;
        idleTicks = 0;
    }

    private void restore(Minecraft minecraft) {
        pinnedPos = null;
        turning = false;
        AetherionConfig.terrainRenderer = savedTerrain;
        minecraft.options.renderDistance().set(savedRenderDistance);
        minecraft.options.enableVsync().set(savedVsync);
        minecraft.options.framerateLimit().set(savedFramerateLimit);
        minecraft.options.hideGui = savedHideGui;
        minecraft.options.pauseOnLostFocus = savedPause;
        minecraft.levelRenderer.allChanged();
    }

    /** JFR, isolated so that a JVM without the jdk.jfr module only loses the attribution. */
    private static final class Jfr {
        private static final String OURS = "com.NiceMan9018.";

        static final class Attribution {
            double aetherion;
            double viaHooks;
            double other;
            final Map<String, Double> aetherionSites = new HashMap<>();
            final Map<String, Double> viaHookSites = new HashMap<>();
            final Map<String, Double> otherSites = new HashMap<>();

            String top(Map<String, Double> sites) {
                double mb = 1024.0 * 1024.0;
                return sites.entrySet().stream().sorted(Map.Entry.<String, Double>comparingByValue().reversed()).limit(8)
                        .map(e -> String.format(Locale.ROOT, "%s %.0f MB", e.getKey(), e.getValue() / mb)).toList().toString();
            }
        }

        @Nullable
        static Object start() {
            try {
                jdk.jfr.Recording recording = new jdk.jfr.Recording();
                recording.enable("jdk.ObjectAllocationSample").with("throttle", "2000/s").withStackTrace();
                recording.setToDisk(true);
                recording.start();
                return recording;
            } catch (Throwable e) {
                LOGGER.warn("[Aetherion alloc] JFR not available: {}", e.toString());
                return null;
            }
        }

        @Nullable
        static Attribution stop(Object handle, java.nio.file.Path file) {
            try (jdk.jfr.Recording recording = (jdk.jfr.Recording) handle) {
                recording.stop();
                Files.createDirectories(file.getParent());
                recording.dump(file);
                Attribution a = new Attribution();
                // A sample's weight is what its thread allocated since its previous sample: a thread's first
                // sample in the recording also carries everything before the recording started. Skip it.
                java.util.Set<Long> seenThreads = new java.util.HashSet<>();
                List<jdk.jfr.consumer.RecordedEvent> events = new ArrayList<>(jdk.jfr.consumer.RecordingFile.readAllEvents(file));
                events.sort(java.util.Comparator.comparing(jdk.jfr.consumer.RecordedEvent::getStartTime));
                for (jdk.jfr.consumer.RecordedEvent event : events) {
                    if (!event.getEventType().getName().equals("jdk.ObjectAllocationSample")) {
                        continue;
                    }
                    jdk.jfr.consumer.RecordedThread thread = event.getThread("eventThread");
                    long threadId = thread == null ? -1 : thread.getJavaThreadId();
                    if (seenThreads.add(threadId)) {
                        continue;
                    }
                    double weight = event.getLong("weight");
                    jdk.jfr.consumer.RecordedStackTrace stack = event.getStackTrace();
                    if (stack == null) {
                        a.other += weight;
                        a.otherSites.merge("(no stack)", weight, Double::sum);
                        continue;
                    }
                    List<jdk.jfr.consumer.RecordedFrame> frames = stack.getFrames();
                    String site = null;
                    boolean siteOurs = false;
                    boolean hook = false;
                    for (jdk.jfr.consumer.RecordedFrame frame : frames) {
                        String type = frame.getMethod().getType().getName();
                        String method = frame.getMethod().getName();
                        boolean ours = type.startsWith(OURS) || method.contains("aetherion$");
                        if (site == null && !library(type)) {
                            site = simple(type) + "." + method;
                            siteOurs = ours;
                        } else if (site != null && ours) {
                            hook = true;
                            break;
                        }
                    }
                    if (site == null) {
                        site = frames.isEmpty() ? "(empty)" : simple(frames.get(0).getMethod().getType().getName()) + "."
                                + frames.get(0).getMethod().getName();
                    }
                    if (siteOurs) {
                        a.aetherion += weight;
                        a.aetherionSites.merge(site, weight, Double::sum);
                    } else if (hook) {
                        a.viaHooks += weight;
                        a.viaHookSites.merge(site, weight, Double::sum);
                    } else {
                        a.other += weight;
                        a.otherSites.merge(site, weight, Double::sum);
                    }
                }
                return a;
            } catch (Throwable e) {
                LOGGER.warn("[Aetherion alloc] JFR recording failed: {}", e.toString());
                return null;
            }
        }

        /** JDK and general-purpose libraries: the allocating frame is the first caller outside them. */
        private static boolean library(String type) {
            return type.startsWith("java.") || type.startsWith("jdk.") || type.startsWith("sun.")
                    || type.startsWith("com.google.") || type.startsWith("it.unimi.") || type.startsWith("org.joml.")
                    || type.startsWith("org.lwjgl.") || type.startsWith("io.netty.") || type.startsWith("com.mojang.serialization.")
                    || type.startsWith("com.mojang.datafixers.") || type.startsWith("org.apache.") || type.startsWith("org.slf4j.");
        }

        private static String simple(String type) {
            int dot = type.lastIndexOf('.');
            return dot < 0 ? type : type.substring(dot + 1);
        }
    }
}
