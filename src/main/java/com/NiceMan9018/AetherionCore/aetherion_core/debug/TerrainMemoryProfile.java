package com.NiceMan9018.AetherionCore.aetherion_core.debug;

import com.NiceMan9018.AetherionCore.aetherion_core.chunk.TerrainRenderer;
import com.NiceMan9018.AetherionCore.aetherion_core.shader.ShaderPackManager;
import com.mojang.logging.LogUtils;
import it.unimi.dsi.fastutil.longs.Long2IntMap;
import java.util.Locale;
import javax.annotation.Nullable;
import net.minecraft.client.Minecraft;
import org.slf4j.Logger;

/**
 * Where terrain's GPU memory goes ({@code -PterrainMemory=<pack in run/shaderpacks>}): meshes the same
 * view without and with the pack in turn, and compares the vertices section by section. Sections that
 * hold a mesh although the visibility search no longer reaches them are counted apart.
 */
final class TerrainMemoryProfile {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final int ROUNDS = 3;
    private static final int QUIET_TICKS = 60;
    private static final int TIMEOUT_TICKS = 1200;

    private final String pack;
    @Nullable
    private TerrainRenderer.GeometrySnapshot first;
    private int run = -1;
    private int ticks;
    private int quiet;
    private long lastBuilt = -1L;

    TerrainMemoryProfile(String pack) {
        this.pack = pack;
    }

    /** Advances by one client tick; returns true when finished. */
    boolean tick(Minecraft minecraft) {
        if (minecraft.screen != null) {
            minecraft.setScreen(null);
        }
        if (run < 0) {
            minecraft.options.pauseOnLostFocus = false;
            minecraft.options.renderDistance().set(12);
            next(minecraft);
            return false;
        }
        boolean packed = run % 2 == 1;
        ticks++;
        TerrainRenderer terrain = TerrainRenderer.primary();
        if (terrain == null || terrain.extendedVertices() != packed) {
            return false;
        }
        boolean still = terrain.isIdle() && terrain.stats.builtTotal > 0 && terrain.stats.builtTotal == lastBuilt;
        lastBuilt = terrain.stats.builtTotal;
        quiet = still ? quiet + 1 : 0;
        if (quiet < QUIET_TICKS && ticks < TIMEOUT_TICKS) {
            return false;
        }
        report(terrain, packed);
        if (run + 1 >= ROUNDS * 2) {
            ShaderPackManager.disable();
            TerrainRenderer.dropUnreachable = true;
            return true;
        }
        next(minecraft);
        return false;
    }

    private void next(Minecraft minecraft) {
        run++;
        // The last round is the control: cut-off sections keep their meshes, as before the fix.
        TerrainRenderer.dropUnreachable = run < (ROUNDS - 1) * 2;
        ticks = 0;
        quiet = 0;
        lastBuilt = -1L;
        if (run % 2 == 1) {
            ShaderPackManager.select(pack, message -> LOGGER.info("[Aetherion memory] {}", message));
        } else {
            ShaderPackManager.disable();
            minecraft.levelRenderer.allChanged();
        }
    }

    private void report(TerrainRenderer terrain, boolean packed) {
        TerrainRenderer.GeometrySnapshot now = terrain.geometrySnapshot();
        long vertices = 0;
        long unreachable = 0;
        int unreachableSections = 0;
        for (Long2IntMap.Entry entry : now.vertices().long2IntEntrySet()) {
            vertices += entry.getIntValue();
            if (!now.reachable().contains(entry.getLongKey())) {
                unreachable += entry.getIntValue();
                unreachableSections++;
            }
        }
        LOGGER.info("[Aetherion memory] {}", String.format(Locale.ROOT,
                "%-8s after %d ticks (%s): %.1f MiB (%.1f allocated, %d meshes dropped, %d built), %d vertices in %d sections (%d reachable); meshed but not reachable: %d sections, %d vertices (%.1f %%)",
                (packed ? "pack" : "no pack") + (TerrainRenderer.dropUnreachable ? "" : " (control)"), ticks, quiet >= QUIET_TICKS ? "settled" : "NOT settled", terrain.arenaUsedBytes() / 1048576.0,
                terrain.arenaCapacityBytes() / 1048576.0, terrain.stats.droppedUnreachable, terrain.stats.builtTotal, vertices,
                now.vertices().size(), now.reachable().size(), unreachableSections, unreachable, 100.0 * unreachable / vertices));
        if (first == null) {
            first = now;
            return;
        }
        int common = 0;
        int different = 0;
        long difference = 0;
        long added = 0;
        long missing = 0;
        long reachableNow = 0;
        long reachableFirst = 0;
        for (Long2IntMap.Entry entry : now.vertices().long2IntEntrySet()) {
            int before = first.vertices().get(entry.getLongKey());
            reachableNow += now.reachable().contains(entry.getLongKey()) ? entry.getIntValue() : 0;
            if (before == 0) {
                added += entry.getIntValue();
                continue;
            }
            common++;
            if (before != entry.getIntValue()) {
                different++;
                difference += entry.getIntValue() - before;
            }
        }
        for (Long2IntMap.Entry entry : first.vertices().long2IntEntrySet()) {
            reachableFirst += first.reachable().contains(entry.getLongKey()) ? entry.getIntValue() : 0;
            if (!now.vertices().containsKey(entry.getLongKey())) {
                missing += entry.getIntValue();
            }
        }
        LOGGER.info("[Aetherion memory] {}", String.format(Locale.ROOT,
                "         against the first run: %d common sections, %d with another vertex count (%+d vertices); only now %d, only then %d vertices; reachable vertices %d vs %d",
                common, different, difference, added, missing, reachableNow, reachableFirst));
    }
}
