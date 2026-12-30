package com.NiceMan9018.AetherionCore.aetherion_core.debug;

import com.NiceMan9018.AetherionCore.aetherion_core.Aetherion_core;
import com.NiceMan9018.AetherionCore.aetherion_core.chunk.TerrainRenderer;
import com.NiceMan9018.AetherionCore.aetherion_core.core.GlCapabilities;
import com.NiceMan9018.AetherionCore.aetherion_core.world.RenderWorldContext;
import com.NiceMan9018.AetherionCore.aetherion_core.world.WorldContextManager;
import com.NiceMan9018.AetherionCore.aetherion_core.world.secondary.SecondaryChunkIngest;
import java.util.List;
import java.util.Locale;
import net.minecraft.world.level.ChunkPos;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.CustomizeGuiOverlayEvent;

/** Adds Aetherion's world contexts to the right side of the F3 screen. */
@EventBusSubscriber(modid = Aetherion_core.MODID, value = Dist.CLIENT)
public final class AetherionDebugOverlay {
    private AetherionDebugOverlay() {
    }

    @SubscribeEvent
    public static void onDebugText(CustomizeGuiOverlayEvent.DebugText event) {
        List<String> right = event.getRight();
        right.add("");
        TerrainRenderer terrain = TerrainRenderer.primary();
        if (terrain == null) {
            right.add("Aetherion terrain: off (vanilla)");
        } else {
            TerrainRenderer.Stats s = terrain.stats;
            right.add(String.format(Locale.ROOT, "Aetherion terrain: %s, %d mesh threads",
                    terrain.tier() != GlCapabilities.Tier.MODERN ? "GL 3.3" : com.NiceMan9018.AetherionCore.aetherion_core.gpu.draw.DrawMethod.direct() ? "GL 4.5" : "GL 4.5 (MDI)", terrain.workerThreads()));
            right.add(String.format(Locale.ROOT, "Sections: %d visible / %d reachable / %d loaded",
                    s.visible, s.reachable, s.known));
            right.add(String.format(Locale.ROOT, "Culled: %d occlusion, %d frustum, %d fog, %d entities; behind walls: %d entities, %d blocks",
                    s.occlusionCulled, s.frustumCulled, s.fogCulled, s.entitiesOccluded,
                    s.entitiesBehindWalls, s.blockEntitiesBehindWalls));
            right.add(String.format(Locale.ROOT, "Quads: %,d drawn, %,d skipped by face groups",
                    s.quadsDrawn, s.quadsSkippedByFaceCulling));
            right.add(String.format(Locale.ROOT, "Draws: %d region calls, %d commands; builds %d, uploads %d",
                    s.regionDraws, s.commands, terrain.pendingBuilds(), s.uploads));
            right.add(String.format(Locale.ROOT, "Geometry: %.1f / %.1f MiB",
                    terrain.arenaUsedBytes() / 1048576.0, terrain.arenaCapacityBytes() / 1048576.0));
        }
        String driver = com.NiceMan9018.AetherionCore.aetherion_core.compat.DriverMessages.describe();
        if (driver != null) {
            right.add(driver);
        }
        String packMemory = com.NiceMan9018.AetherionCore.aetherion_core.shader.pipeline.PackPipelines.packMemoryLine();
        if (packMemory != null) {
            right.add(packMemory);
        }
        com.NiceMan9018.AetherionCore.aetherion_core.particle.ParticleCulling.Counts p =
                com.NiceMan9018.AetherionCore.aetherion_core.particle.ParticleCulling.last;
        right.add(String.format(Locale.ROOT, "Particles: %d drawn of %d; culled %d frustum, %d distance (%d fading), %d occlusion, %d tiny,"
                + " %d transparent/dead, %d over budget", p.drawn, p.tested, p.frustumCulled, p.distanceCulled, p.faded,
                p.occlusionCulled, p.sizeCulled, p.alphaCulled, p.budgetCulled));
        String pack = com.NiceMan9018.AetherionCore.aetherion_core.nativepack.NativePacks.describe();
        if (pack != null) {
            right.add(pack);
        }
        WorldContextManager manager = WorldContextManager.get();
        if (manager.isDormant()) {
            right.add("Aetherion: dormant");
            return;
        }
        right.add("Aetherion: " + manager.secondaries().size() + " secondary world(s)");
        for (RenderWorldContext context : manager.secondaries()) {
            right.add(describe(context));
        }
    }

    static String describe(RenderWorldContext context) {
        SecondaryChunkIngest ingest = context.ingest();
        ChunkPos focus = context.focus();
        return String.format(Locale.ROOT, "%s: %d chunks, %d queued, %d dirty, focus %s, t=%d, eye=%s",
                context.level().dimension().location(),
                context.level().getChunkSource().getLoadedChunksCount(),
                ingest == null ? 0 : ingest.pendingCount(),
                context.dirtySections().size(),
                focus == null ? "-" : focus.x + "," + focus.z,
                context.level().getDayTime(),
                context.state().eyeMedium);
    }
}
