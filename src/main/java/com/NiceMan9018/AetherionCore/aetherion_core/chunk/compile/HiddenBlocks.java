package com.NiceMan9018.AetherionCore.aetherion_core.chunk.compile;

import com.NiceMan9018.AetherionCore.aetherion_core.chunk.TerrainRenderer;
import com.NiceMan9018.AetherionCore.aetherion_core.world.RenderWorldContext;
import com.NiceMan9018.AetherionCore.aetherion_core.world.WorldContextManager;
import it.unimi.dsi.fastutil.longs.LongIterator;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongSet;
import it.unimi.dsi.fastutil.longs.LongSets;
import java.util.HashMap;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Portal blocks that are there but not drawn, by dimension: a companion mod draws something in their place.
 * Any other block at such a position is drawn.
 * Changed on the render thread; the sets are never modified once workers can see them.
 */
public final class HiddenBlocks {
    private static volatile Map<ResourceKey<Level>, LongSet> hidden = Map.of();

    private HiddenBlocks() {
    }

    public static LongSet in(ResourceKey<Level> dimension) {
        return hidden.getOrDefault(dimension, LongSets.EMPTY_SET);
    }

    public static void set(ResourceKey<Level> dimension, LongSet positions) {
        LongSet before = in(dimension);
        if (before.equals(positions)) {
            return;
        }
        LongSet after = LongSets.unmodifiable(new LongOpenHashSet(positions));
        Map<ResourceKey<Level>, LongSet> next = new HashMap<>(hidden);
        if (after.isEmpty()) {
            next.remove(dimension);
        } else {
            next.put(dimension, after);
        }
        hidden = Map.copyOf(next);

        remesh(Minecraft.getInstance().level, dimension, before, after);
        for (RenderWorldContext context : WorldContextManager.get().secondaries()) {
            remesh(context.level(), dimension, before, after);
        }
    }

    private static void remesh(ClientLevel level, ResourceKey<Level> dimension, LongSet before, LongSet after) {
        if (level == null || level.dimension() != dimension) {
            return;
        }
        for (LongIterator it = before.iterator(); it.hasNext(); ) {
            long pos = it.nextLong();
            if (!after.contains(pos)) {
                remesh(level, BlockPos.of(pos));
            }
        }
        for (LongIterator it = after.iterator(); it.hasNext(); ) {
            long pos = it.nextLong();
            if (!before.contains(pos)) {
                remesh(level, BlockPos.of(pos));
            }
        }
    }

    private static void remesh(ClientLevel level, BlockPos pos) {
        BlockState state = level.getBlockState(pos);
        level.sendBlockUpdated(pos, state, state, Block.UPDATE_IMMEDIATE);
        TerrainRenderer terrain = TerrainRenderer.primary();
        if (terrain != null && level == Minecraft.getInstance().level) {
            terrain.showNextFrame(pos);
        }
    }
}
