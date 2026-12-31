package com.NiceMan9018.AetherionCore.aetherion_core.chunk.graph;

import com.NiceMan9018.AetherionCore.aetherion_core.chunk.FaceGroups;
import com.NiceMan9018.AetherionCore.aetherion_core.chunk.TerrainLayer;
import java.util.List;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.block.entity.BlockEntity;

/**
 * One 16³ chunk section's render state. Every field is owned by the render thread except
 * {@link #version}, which mesh workers read to drop work that has gone stale.
 */
public final class RenderSection {
    /** Visibility between all pairs of faces: what an unbuilt or empty section is treated as. */
    public static final long ALL_VISIBLE = (1L << 36) - 1L;

    public final int x;
    public final int y;
    public final int z;
    public final long key;
    public final RenderRegion region;

    /** The sections beside it as the occlusion search found them (its face order); null when not known. */
    final RenderSection[] beside = new RenderSection[6];

    /** Bumped whenever the section changes; a build started at an older version is discarded. */
    public volatile int version;
    public boolean dirty = true;
    /** The {@link #version} of what is on screen. */
    public int shownVersion;
    public boolean important;
    /** Its newest build was urgent (a block just placed or broken): the result goes ahead of the others. */
    public volatile boolean urgentResult;
    public boolean built;
    public boolean removed;
    /** When it was last seen or needed behind a portal; 0 when not looked at yet. */
    public long lastWanted;

    /** Bit {@code from * 6 + to} is set when a sightline can enter through face {@code from} and leave through {@code to}. */
    public long visibility = ALL_VISIBLE;

    /** Its full opaque blocks for sight lines, see {@code SightGrid}; null when it has none. */
    public long[] opaque;

    // Mesh, in the arena. Offsets are in vertices, relative to allocOffset.
    public int allocOffset = -1;
    /** Bit per {@link TerrainLayer} that has quads, so empty layers cost nothing per frame. */
    public int layerMask;
    public int allocCount;
    public final int[] groupStart = new int[TerrainLayer.COUNT * FaceGroups.COUNT];
    public final int[] groupQuads = new int[TerrainLayer.COUNT * FaceGroups.COUNT];

    /** The groups that have quads, as (slot, first vertex, quads) in slot order: all the draw list reads per frame. */
    public int[] draws = NO_DRAWS;
    private static final int[] NO_DRAWS = new int[0];

    /** After the groups changed: brings {@link #layerMask} and {@link #draws} in line. */
    public void groupsChanged() {
        int mask = 0;
        int used = 0;
        for (int quads : groupQuads) {
            used += quads > 0 ? 1 : 0;
        }
        int[] list = used == 0 ? NO_DRAWS : new int[used * 3];
        int at = 0;
        for (int slot = 0; slot < groupQuads.length; slot++) {
            if (groupQuads[slot] > 0) {
                mask |= 1 << slot / FaceGroups.COUNT;
                list[at++] = slot;
                list[at++] = allocOffset + groupStart[slot];
                list[at++] = groupQuads[slot];
            }
        }
        layerMask = mask;
        draws = list;
    }

    // Translucent quads kept on the CPU for re-sorting: original order + region-local centroids.
    public long translucentData;
    public int translucentQuads;
    public float[] translucentCentroids;
    public double sortX = Double.NaN;
    public double sortY;
    public double sortZ;

    /** The occlusion search that last reached this section ({@code Stats.graphSearches}); entity culling (7.4). */
    public long searchStamp = -1L;

    public List<BlockEntity> blockEntities = List.of();
    public List<BlockEntity> globalBlockEntities = List.of();

    public RenderSection(int x, int y, int z, RenderRegion region) {
        this.x = x;
        this.y = y;
        this.z = z;
        this.key = SectionPos.asLong(x, y, z);
        this.region = region;
    }

    /** It left the world: nothing may lead to it any more. */
    public void unlink() {
        for (int face = 0; face < 6; face++) {
            if (beside[face] != null) {
                beside[face].beside[face ^ 1] = null;
                beside[face] = null;
            }
        }
    }

    public int originX() {
        return x << 4;
    }

    public int originY() {
        return y << 4;
    }

    public int originZ() {
        return z << 4;
    }

    public boolean hasGeometry() {
        return allocCount > 0;
    }

    /** Has geometry or block entities, or is waiting to be built. */
    public boolean relevant() {
        return allocCount > 0 || dirty || !built || !blockEntities.isEmpty();
    }

    public void markDirty(boolean important) {
        region.relevantStale = true;
        dirty = true;
        this.important |= important;
        version++;
    }
}
