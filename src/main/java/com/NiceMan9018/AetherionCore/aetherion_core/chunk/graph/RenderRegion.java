package com.NiceMan9018.AetherionCore.aetherion_core.chunk.graph;

import com.NiceMan9018.AetherionCore.aetherion_core.chunk.TerrainLayer;
import com.NiceMan9018.AetherionCore.aetherion_core.gpu.vertex.TerrainFormat;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;

/**
 * 8 × 4 × 8 sections that share a vertex coordinate space, so all their visible geometry in one layer
 * is drawn with a single multi-draw call and one offset uniform.
 */
public final class RenderRegion {
    public final int x;
    public final int y;
    public final int z;
    public int sections;

    /** This region's sections reached by the last occlusion search, nearest first. */
    public ObjectArrayList<RenderSection> reachable = new ObjectArrayList<>(256);
    /** What searches still being sorted found here, and their stamps ({@link RegionGroups}). */
    @SuppressWarnings("unchecked")
    final ObjectArrayList<RenderSection>[] coming = new ObjectArrayList[RegionGroups.SLOTS];
    final long[] comingStamp = new long[RegionGroups.SLOTS];

    {
        for (int slot = 0; slot < RegionGroups.SLOTS; slot++) {
            coming[slot] = new ObjectArrayList<>();
            comingStamp[slot] = -1L;
        }
    }

    /** Those of {@link #reachable} with something to draw or to build: most are plain air or solid rock. */
    public final ObjectArrayList<RenderSection> relevant = new ObjectArrayList<>();
    public boolean relevantStale = true;

    public ObjectArrayList<RenderSection> relevant() {
        if (relevantStale) {
            relevantStale = false;
            commandsKept = false;
            relevant.clear();
            for (int i = 0, n = reachable.size(); i < n; i++) {
                RenderSection section = reachable.get(i);
                if (section.relevant() && !section.removed) {
                    relevant.add(section);
                }
            }
        }
        return relevant;
    }

    // Drawing, render thread only.
    /** Per layer this frame's commands, as (quads, base vertex); {@link #commandCount} of them. */
    public final int[][] commands = new int[TerrainLayer.COUNT][64];
    /** Where its sections lie in this frame's visible list. */
    public int visibleFrom;
    public int visibleTo;
    /** All of {@link #relevant()} is in the visible list: no fog or frustum edge runs through the region. */
    public boolean whole;
    /** {@link #commands} are those of the whole region, for a camera with the keys below. */
    private boolean commandsKept;
    private long keptX;
    private long keptY;
    private long keptZ;
    private boolean keptCulling;
    public long quadsDrawn;
    public long quadsSkipped;
    public final int[] firstCommand = new int[TerrainLayer.COUNT];
    public final int[] commandCount = new int[TerrainLayer.COUNT];

    public RenderRegion(int x, int y, int z) {
        this.x = x;
        this.y = y;
        this.z = z;
    }

    public void addCommand(int layer, int quads, int baseVertex) {
        int[] list = commands[layer];
        int at = commandCount[layer]++ * 2;
        if (at == list.length) {
            commands[layer] = list = java.util.Arrays.copyOf(list, at * 2);
        }
        list[at] = quads;
        list[at + 1] = baseVertex;
    }

    /** Whether the commands of an earlier frame still hold; if not, they are to be built anew now. */
    public boolean keepsCommands(long keyX, long keyY, long keyZ, boolean faceCulling) {
        if (whole && commandsKept && keptX == keyX && keptY == keyY && keptZ == keyZ && keptCulling == faceCulling) {
            return true;
        }
        commandsKept = whole;
        keptX = keyX;
        keptY = keyY;
        keptZ = keyZ;
        keptCulling = faceCulling;
        java.util.Arrays.fill(commandCount, 0);
        quadsDrawn = 0;
        quadsSkipped = 0;
        return false;
    }

    public boolean hasCommands() {
        for (int count : commandCount) {
            if (count > 0) {
                return true;
            }
        }
        return false;
    }

    public static int regionX(int sectionX) {
        return sectionX >> 3;
    }

    public static int regionY(int sectionY) {
        return sectionY >> 2;
    }

    public static int regionZ(int sectionZ) {
        return sectionZ >> 3;
    }

    public static long key(int rx, int ry, int rz) {
        return ((long) rx & 0x3FFFFFL) << 42 | ((long) ry & 0xFFFFFL) << 22 | ((long) rz & 0x3FFFFFL);
    }

    public int originX() {
        return x * TerrainFormat.REGION_WIDTH_SECTIONS * 16;
    }

    public int originY() {
        return y * TerrainFormat.REGION_HEIGHT_SECTIONS * 16;
    }

    public int originZ() {
        return z * TerrainFormat.REGION_WIDTH_SECTIONS * 16;
    }
}
