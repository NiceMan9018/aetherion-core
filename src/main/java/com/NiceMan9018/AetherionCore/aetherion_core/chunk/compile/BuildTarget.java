package com.NiceMan9018.AetherionCore.aetherion_core.chunk.compile;

import com.NiceMan9018.AetherionCore.aetherion_core.chunk.result.MeshResult;
import it.unimi.dsi.fastutil.longs.LongSet;
import it.unimi.dsi.fastutil.longs.LongSets;

/** Where workers deliver results. Implemented by the terrain renderer; must be thread-safe. */
public interface BuildTarget {
    boolean isClosed();

    /** Takes ownership of {@code result}'s native memory (freeing it if the target is closed). */
    void accept(MeshResult result);

    /** Called once per task whether it produced a result, was stale or failed. */
    void taskFinished();

    /** Whether meshes carry the extended vertex (see {@code TerrainFormat}). */
    default boolean extendedVertices() {
        return false;
    }

    /** Positions whose blocks are left out of the meshes. */
    default LongSet hiddenBlocks() {
        return LongSets.EMPTY_SET;
    }
}
