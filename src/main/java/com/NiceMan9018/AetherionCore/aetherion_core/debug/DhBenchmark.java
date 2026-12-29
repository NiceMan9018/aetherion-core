package com.NiceMan9018.AetherionCore.aetherion_core.debug;

import com.NiceMan9018.AetherionCore.aetherion_core.shader.ShaderPackManager;
import com.NiceMan9018.AetherionCore.aetherion_core.shader.pipeline.PackPipelines;
import com.mojang.logging.LogUtils;
import com.seibel.distanthorizons.api.DhApi;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import javax.annotation.Nullable;
import net.minecraft.client.Minecraft;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.GameType;
import net.neoforged.neoforge.client.event.RenderFrameEvent;
import net.neoforged.neoforge.common.NeoForge;
import org.slf4j.Logger;

/**
 * What Distant Horizons costs per frame ({@code -PdhBenchmark[=<start of a setting's name>]}, DH.7), in the frozen world of the comparison
 * with Iris (run-dh-compare): without a pack and with each pack that draws DH's terrain, DH off and on in
 * turn, so a slow drift hits both; then a pack's own distant shadows off and on. Still camera, render
 * distance 12, DH at 64 chunks, no VSync. Reports each run and the median per setting.
 */
final class DhBenchmark {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final String CALLER = "Aetherion benchmark";
    private static final String SHADOWS = "DISTANT_HORIZONS_SHADOWMAP";
    private static final int SETTLE_TICKS = 160;
    private static final long MEASURE_NANOS = 5_000_000_000L;
    private static final int ROUNDS = 3;

    private record Run(String name, @Nullable String pack, boolean dh, @Nullable String shadows) {
    }

    private static final List<Long> frames = new ArrayList<>();
    private static boolean recording;
    private static long last;

    private final List<Run> runs = new ArrayList<>();
    private final Map<String, List<Double>> results = new LinkedHashMap<>();
    private int index = -1;
    private int ticks;
    private long measureStart;
    @Nullable
    private String loadedPack;

    private static void onFrame(RenderFrameEvent.Pre event) {
        if (recording) {
            long now = System.nanoTime();
            if (last != 0L) {
                frames.add(now - last);
            }
            last = now;
        }
    }

    /** Advances by one client tick; returns true when finished. */
    boolean tick(Minecraft minecraft) {
        if (minecraft.screen != null) {
            minecraft.setScreen(null);
        }
        if (index < 0) {
            setUp(minecraft);
            onlyWanted();
            index = 0;
            start();
            return false;
        }
        Run run = runs.get(index);
        ticks++;
        if (!recording) {
            // The settled time counts from when the pack is there.
            if (run.pack() != null && !(PackPipelines.isActive() && ShaderPackManager.current() != null
                    && ShaderPackManager.current().name().equals(run.pack()) && PackPipelines.hasDhTerrain() == run.dh())) {
                ticks = Math.min(ticks, 1);
            }
            if (ticks >= SETTLE_TICKS) {
                frames.clear();
                last = 0L;
                measureStart = System.nanoTime();
                recording = true;
            }
            return false;
        }
        if (System.nanoTime() - measureStart < MEASURE_NANOS) {
            return false;
        }
        recording = false;
        report(run);
        if (++index < runs.size()) {
            start();
            return false;
        }
        LOGGER.info("[Aetherion benchmark] DH RESULTS (median of {} runs):", ROUNDS);
        results.forEach((name, ms) -> {
            double median = ms.stream().sorted().skip(ms.size() / 2).findFirst().orElse(0.0);
            LOGGER.info("[Aetherion benchmark]   {}", String.format(Locale.ROOT, "%-46s %6.2f ms  %6.1f FPS  runs %s", name, median, 1000.0 / median,
                    ms.stream().map(v -> String.format(Locale.ROOT, "%.2f", v)).toList()));
        });
        ShaderPackManager.disable();
        return true;
    }

    private void setUp(Minecraft minecraft) {
        // Here, not by annotation: without Distant Horizons this class must not be loaded.
        NeoForge.EVENT_BUS.addListener(RenderFrameEvent.Pre.class, DhBenchmark::onFrame);
        minecraft.options.pauseOnLostFocus = false;
        minecraft.options.hideGui = true;
        minecraft.options.renderDistance().set(12);
        minecraft.options.enableVsync().set(false);
        minecraft.options.framerateLimit().set(260);
        minecraft.getWindow().updateVsync(false);
        minecraft.getWindow().setFramerateLimit(260);
        DhApi.Delayed.configs.worldGenerator().enableDistantWorldGeneration().setValue(false, CALLER);
        DhApi.Delayed.configs.graphics().chunkRenderDistance().setValue(64, CALLER);
        MinecraftServer server = minecraft.getSingleplayerServer();
        java.util.UUID id = minecraft.player.getUUID();
        server.submit(() -> {
            server.getGameRules().getRule(GameRules.RULE_DAYLIGHT).set(false, server);
            server.overworld().setDayTime(4000L);
            ServerPlayer player = server.getPlayerList().getPlayer(id);
            player.setGameMode(GameType.SPECTATOR);
            player.teleportTo(server.overworld(), -124.5, 150.0, -46.5, -98.0F, 6.0F);
        }).join();

        List<String> packs = new ArrayList<>();
        try (var files = Files.list(minecraft.gameDirectory.toPath().resolve("shaderpacks"))) {
            files.map(Path::getFileName).map(Path::toString).filter(n -> n.startsWith("Bliss") || n.startsWith("Complementary"))
                    .filter(n -> n.endsWith(".zip")).sorted().forEach(packs::add);
        } catch (IOException e) {
            LOGGER.error("[Aetherion benchmark] no packs", e);
        }
        add("no pack", null, null, false, true);
        for (String pack : packs) {
            add(pack.substring(0, pack.indexOf('_')).replaceAll("[^A-Za-z]", ""), pack, "false", false, true);
        }
        for (String pack : packs) {
            if (pack.startsWith("Bliss")) {
                for (int i = 0; i < ROUNDS; i++) {
                    runs.add(new Run("Bliss, DH on, distance 384, its shadows off", pack, true, "false384"));
                    runs.add(new Run("Bliss, DH on, distance 384, its shadows on", pack, true, "true384"));
                }
            }
        }
    }

    /** {@code -PdhBenchmark=<text>}: only the settings whose name starts with it. */
    private void onlyWanted() {
        String only = System.getProperty("aetherion.dhBenchmarkOnly", "");
        runs.removeIf(run -> !run.name().toLowerCase(Locale.ROOT).startsWith(only.toLowerCase(Locale.ROOT)));
    }

    private void add(String name, @Nullable String pack, @Nullable String shadows, boolean first, boolean second) {
        for (int i = 0; i < ROUNDS; i++) {
            runs.add(new Run(name + ", DH " + (first ? "on" : "off"), pack, first, shadows));
            runs.add(new Run(name + ", DH " + (second ? "on" : "off"), pack, second, shadows));
        }
    }

    private void start() {
        ticks = 0;
        Run run = runs.get(index);
        DhApi.Delayed.configs.graphics().renderingEnabled().setValue(run.dh(), CALLER);
        if (run.pack() == null) {
            ShaderPackManager.disable();
        } else if (!run.pack().equals(loadedPack)) {
            ShaderPackManager.select(run.pack(), message -> LOGGER.info("[Aetherion benchmark] {}", message));
        }
        if (run.pack() != null && run.pack().startsWith("Bliss") && run.pack().equals(loadedPack)) {
            boolean far = run.shadows().endsWith("384");
            try {
                ShaderPackManager.setOptions(Map.of(SHADOWS, Boolean.toString(run.shadows().startsWith("true")),
                        "shadowDistance", far ? "384.0" : "128.0"), message -> LOGGER.info("[Aetherion benchmark] {}", message));
            } catch (IOException e) {
                LOGGER.error("[Aetherion benchmark] options", e);
            }
        }
        loadedPack = run.pack();
    }

    private void report(Run run) {
        long[] sorted = frames.stream().mapToLong(Long::longValue).toArray();
        Arrays.sort(sorted);
        double mean = Arrays.stream(sorted).average().orElse(0) / 1.0e6;
        results.computeIfAbsent(run.name(), n -> new ArrayList<>()).add(mean);
        LOGGER.info("[Aetherion benchmark] {}: {} frames, mean {} ms, p99 {} ms, DH terrain by the pack {}, its shadows {}", run.name(), sorted.length,
                String.format(Locale.ROOT, "%.2f", mean), String.format(Locale.ROOT, "%.2f", sorted[(int) (sorted.length * 0.99)] / 1.0e6),
                PackPipelines.hasDhTerrain(), PackPipelines.hasDhShadow());
    }
}
