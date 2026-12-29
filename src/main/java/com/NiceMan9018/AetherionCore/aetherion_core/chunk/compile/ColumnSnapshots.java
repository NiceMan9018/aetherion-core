package com.NiceMan9018.AetherionCore.aetherion_core.chunk.compile;

import com.NiceMan9018.AetherionCore.aetherion_core.mixin.accessor.RenderRegionCacheAccessor;
import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.objects.ObjectIterator;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.chunk.RenderChunkRegion;
import net.minecraft.client.renderer.chunk.RenderRegionCache;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.LevelChunk;

/**
 * The block copies workers read, kept for a short while. Vanilla's {@link RenderRegionCache} copies a chunk
 * column from bottom to top and is thrown away after every pass; while terrain loads that meant the same
 * columns again every frame. A column is copied anew once it changes ({@link #changed}), is replaced, or its
 * copy is one second old. Render thread only.
 */
public final class ColumnSnapshots {
    private static final long KEEP_NANOS = 1_000_000_000L;

    private record Column(LevelChunk chunk, long since) { }

    private final RenderRegionCache cache = new RenderRegionCache();
    private final Long2ObjectMap<?> copies = ((RenderRegionCacheAccessor) cache).aetherion$columns();
    private final Long2ObjectOpenHashMap<Column> columns = new Long2ObjectOpenHashMap<>();
    private long lastSweep;

    public RenderChunkRegion region(ClientLevel level, int x, int y, int z) {
        long now = System.nanoTime();
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                long key = ChunkPos.asLong(x + dx, z + dz);
                LevelChunk chunk = level.getChunk(x + dx, z + dz);
                Column column = columns.get(key);
                if (column == null || column.chunk != chunk || now - column.since > KEEP_NANOS) {
                    copies.remove(key);
                    columns.put(key, new Column(chunk, now));
                }
            }
        }
        return cache.createRegion(level, SectionPos.of(x, y, z), false);
    }

    /** Something in this column changed. */
    public void changed(int x, int z) {
        long key = ChunkPos.asLong(x, z);
        if (columns.remove(key) != null) {
            copies.remove(key);
        }
    }

    /** Once per frame: gives back the copies nobody may use any more. */
    public void sweep() {
        if (columns.isEmpty()) {
            return;
        }
        long now = System.nanoTime();
        if (now - lastSweep < KEEP_NANOS / 4) {
            return;
        }
        lastSweep = now;
        ObjectIterator<Long2ObjectMap.Entry<Column>> it = columns.long2ObjectEntrySet().fastIterator();
        while (it.hasNext()) {
            Long2ObjectMap.Entry<Column> entry = it.next();
            if (now - entry.getValue().since > KEEP_NANOS) {
                copies.remove(entry.getLongKey());
                it.remove();
            }
        }
    }

    public void clear() {
        copies.clear();
        columns.clear();
    }

    public int size() {
        return columns.size();
    }
}
