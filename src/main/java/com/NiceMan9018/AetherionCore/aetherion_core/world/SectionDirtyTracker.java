package com.NiceMan9018.AetherionCore.aetherion_core.world;

import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongSet;
import net.minecraft.core.SectionPos;

/**
 * Sections of one world that need re-meshing. Render thread only. Filled by
 * {@code DetachedLevelRenderer} for secondary levels; drained each frame by that world's
 * {@code TerrainRenderer}.
 */
public final class SectionDirtyTracker {
    private final LongOpenHashSet dirty = new LongOpenHashSet();
    private long marked;
    private boolean chunksChanged;

    public void mark(int sectionX, int sectionY, int sectionZ) {
        dirty.add(SectionPos.asLong(sectionX, sectionY, sectionZ));
        marked++;
    }

    /** A chunk arrived or left: the occlusion graph must be searched again. */
    public void markChunksChanged() {
        chunksChanged = true;
    }

    public boolean consumeChunksChanged() {
        boolean changed = chunksChanged;
        chunksChanged = false;
        return changed;
    }

    /** Marks recorded since the world opened, including ones already drained. */
    public long markedTotal() {
        return marked;
    }

    public void markWithNeighbors(int sectionX, int sectionY, int sectionZ) {
        for (int dx = -1; dx <= 1; dx++) {
            for (int dy = -1; dy <= 1; dy++) {
                for (int dz = -1; dz <= 1; dz++) {
                    mark(sectionX + dx, sectionY + dy, sectionZ + dz);
                }
            }
        }
    }

    /** Same coverage as vanilla's {@code setBlocksDirty(x-1..x+1, …)} for a single block change. */
    public void markBlock(int x, int y, int z) {
        for (int sx = SectionPos.blockToSectionCoord(x - 1); sx <= SectionPos.blockToSectionCoord(x + 1); sx++) {
            for (int sy = SectionPos.blockToSectionCoord(y - 1); sy <= SectionPos.blockToSectionCoord(y + 1); sy++) {
                for (int sz = SectionPos.blockToSectionCoord(z - 1); sz <= SectionPos.blockToSectionCoord(z + 1); sz++) {
                    mark(sx, sy, sz);
                }
            }
        }
    }

    public int size() {
        return dirty.size();
    }

    /** Live view for the consumer; it removes what it has scheduled. */
    public LongSet view() {
        return dirty;
    }

    public void clear() {
        dirty.clear();
    }
}
