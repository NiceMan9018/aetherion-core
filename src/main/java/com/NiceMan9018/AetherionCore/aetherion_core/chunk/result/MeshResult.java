package com.NiceMan9018.AetherionCore.aetherion_core.chunk.result;

import com.NiceMan9018.AetherionCore.aetherion_core.chunk.FaceGroups;
import com.NiceMan9018.AetherionCore.aetherion_core.chunk.TerrainLayer;
import com.NiceMan9018.AetherionCore.aetherion_core.chunk.graph.RenderSection;
import java.util.List;
import net.minecraft.world.level.block.entity.BlockEntity;
import org.lwjgl.system.MemoryUtil;

/**
 * A finished section mesh, handed from a worker to the render thread. Owns native memory until the
 * render thread uploads it (or discards it); {@link #free()} is safe to call more than once.
 */
public final class MeshResult {
    public final RenderSection section;
    public final int version;

    /** All layers' vertices, layer by layer and face group by face group; 0 when empty. */
    public long data;
    public int vertexCount;
    public final int[] groupStart = new int[TerrainLayer.COUNT * FaceGroups.COUNT];
    public final int[] groupQuads = new int[TerrainLayer.COUNT * FaceGroups.COUNT];
    public int largestGroupQuads;
    public long visibility = RenderSection.ALL_VISIBLE;

    /** Its full opaque blocks for sight lines, see {@code SightGrid}; null when it has none. */
    public long[] opaque;

    /** Translucent quads in build order with their region-local centers, for later re-sorting. */
    public long translucentData;
    public int translucentQuads;
    public float[] translucentCentroids;
    public double sortX;
    public double sortY;
    public double sortZ;

    public List<BlockEntity> blockEntities = List.of();
    public List<BlockEntity> globalBlockEntities = List.of();

    public MeshResult(RenderSection section, int version) {
        this.section = section;
        this.version = version;
    }

    public void free() {
        if (data != 0L) {
            MemoryUtil.nmemFree(data);
            data = 0L;
        }
        if (translucentData != 0L) {
            MemoryUtil.nmemFree(translucentData);
            translucentData = 0L;
        }
    }
}
