package com.NiceMan9018.AetherionCore.aetherion_core.debug;

import com.mojang.logging.LogUtils;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import javax.annotation.Nullable;
import org.slf4j.Logger;

/**
 * Phase 7.1: where the render thread spends its time while it draws the world, from JFR method
 * samples (Java and native, every millisecond). Only samples whose stack is inside
 * {@code LevelRenderer.renderLevel} count. Reports the methods with the most samples on top of the
 * stack ("self") and the methods most often anywhere on it ("total"), as shares of those samples.
 * Isolated so a JVM without the jdk.jfr module only loses this report.
 */
final class CpuSamples {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final String RENDER_THREAD = "Render thread";
    private static final String INSIDE = "net.minecraft.client.renderer.LevelRenderer.renderLevel";

    @Nullable
    private Object recording;

    void start() {
        try {
            jdk.jfr.Recording r = new jdk.jfr.Recording();
            r.enable("jdk.ExecutionSample").withPeriod(java.time.Duration.ofMillis(1)).withStackTrace();
            r.enable("jdk.NativeMethodSample").withPeriod(java.time.Duration.ofMillis(1)).withStackTrace();
            r.start();
            recording = r;
        } catch (Throwable t) {
            LOGGER.warn("[Aetherion scene] JFR not available, no method samples: {}", t.toString());
        }
    }

    /** Stops, writes {@code file}, and returns report lines (empty if JFR was not available). */
    List<String> stop(Path file, int top) {
        List<String> lines = new ArrayList<>();
        if (recording == null) {
            return lines;
        }
        try (jdk.jfr.Recording r = (jdk.jfr.Recording) recording) {
            r.stop();
            Files.createDirectories(file.getParent());
            r.dump(file);
            Map<String, Integer> self = new HashMap<>();
            Map<String, Integer> total = new HashMap<>();
            int samples = 0;
            int nativeSamples = 0;
            for (jdk.jfr.consumer.RecordedEvent event : jdk.jfr.consumer.RecordingFile.readAllEvents(file)) {
                String type = event.getEventType().getName();
                boolean isNative = type.equals("jdk.NativeMethodSample");
                if (!isNative && !type.equals("jdk.ExecutionSample")) {
                    continue;
                }
                jdk.jfr.consumer.RecordedThread thread = event.getThread("sampledThread");
                jdk.jfr.consumer.RecordedStackTrace stack = event.getStackTrace();
                if (thread == null || stack == null || !RENDER_THREAD.equals(thread.getJavaName())) {
                    continue;
                }
                List<jdk.jfr.consumer.RecordedFrame> frames = stack.getFrames();
                List<String> names = new ArrayList<>(frames.size());
                for (jdk.jfr.consumer.RecordedFrame frame : frames) {
                    names.add(frame.getMethod().getType().getName() + "." + frame.getMethod().getName());
                }
                if (!names.contains(INSIDE)) {
                    continue;
                }
                samples++;
                nativeSamples += isNative ? 1 : 0;
                self.merge(names.get(0) + (isNative ? " (native)" : ""), 1, Integer::sum);
                Set<String> seen = new HashSet<>();
                for (String name : names) {
                    if (seen.add(name)) {
                        total.merge(name, 1, Integer::sum);
                    }
                }
            }
            int n = Math.max(1, samples);
            lines.add(String.format(Locale.ROOT, "%d render-thread samples inside renderLevel (%d in native code)", samples, nativeSamples));
            lines.add("self (top of stack):");
            sorted(self).stream().limit(top).forEach(e -> lines.add(String.format(Locale.ROOT, "  %5.1f %%  %s", 100.0 * e.getValue() / n, e.getKey())));
            lines.add("total (anywhere on the stack, below renderLevel):");
            sorted(total).stream().filter(e -> e.getValue() < n).limit(top * 2L)
                    .forEach(e -> lines.add(String.format(Locale.ROOT, "  %5.1f %%  %s", 100.0 * e.getValue() / n, e.getKey())));
        } catch (Throwable t) {
            lines.add("method samples failed: " + t);
        }
        recording = null;
        return lines;
    }

    private static List<Map.Entry<String, Integer>> sorted(Map<String, Integer> counts) {
        List<Map.Entry<String, Integer>> list = new ArrayList<>(counts.entrySet());
        list.sort((a, b) -> Integer.compare(b.getValue(), a.getValue()));
        return list;
    }
}
