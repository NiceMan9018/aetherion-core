package com.NiceMan9018.AetherionCore.aetherion_core.chunk;

import com.NiceMan9018.AetherionCore.aetherion_core.Aetherion_core;
import com.NiceMan9018.AetherionCore.aetherion_core.api.event.SecondaryLevelEvent;
import com.NiceMan9018.AetherionCore.aetherion_core.world.RenderWorldContext;
import com.NiceMan9018.AetherionCore.aetherion_core.world.WorldContextManager;
import net.minecraft.world.level.ChunkPos;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.level.ChunkEvent;

/** Frees a chunk's meshes when the client unloads it (vanilla's renderer has no unload callback). */
@EventBusSubscriber(modid = Aetherion_core.MODID, value = Dist.CLIENT)
public final class TerrainEvents {
    private TerrainEvents() {
    }

    @SubscribeEvent
    public static void onChunkUnload(ChunkEvent.Unload event) {
        TerrainRenderer terrain = TerrainRenderer.primary();
        if (terrain != null && event.getLevel() == terrain.level()) {
            ChunkPos pos = event.getChunk().getPos();
            terrain.onChunkUnloaded(pos.x, pos.z);
        }
    }

    /** Same for a secondary world: its chunk events arrive as {@link SecondaryLevelEvent}s. */
    @SubscribeEvent
    public static void onSecondaryChunkUnload(SecondaryLevelEvent.ChunkUnload event) {
        for (RenderWorldContext context : WorldContextManager.get().secondaries()) {
            if (context.level() == event.getLevel()) {
                context.dirtySections().markChunksChanged();
                if (context.portalRenderer() != null && context.portalRenderer().terrain() != null) {
                    ChunkPos pos = event.getChunk().getPos();
                    context.portalRenderer().terrain().onChunkUnloaded(pos.x, pos.z);
                }
            }
        }
    }
}
