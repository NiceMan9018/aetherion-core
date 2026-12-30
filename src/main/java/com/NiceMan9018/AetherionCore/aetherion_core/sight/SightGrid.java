package com.NiceMan9018.AetherionCore.aetherion_core.sight;

import java.util.concurrent.atomic.AtomicReferenceArray;

/**
 * The full opaque blocks of the built sections around the camera, one bit each. The render thread writes it as
 * sections are built, the sight worker reads it meanwhile: a cell is never changed, only replaced. Sections whose
 * places coincide are far apart, the newer one stays; a section that is not here is unknown, never air.
 */
public final class SightGrid {
    /** What is known of one section; {@code opaque} is null when it has no opaque block. */
    record Cell(int x, int y, int z, long[] opaque) {
        boolean opaqueAt(int blockX, int blockY, int blockZ) {
            return opaque != null && (opaque[(blockY & 15) << 2 | (blockZ & 15) >> 2] >>> ((blockZ & 3) << 4 | blockX & 15) & 1L) != 0L;
        }
    }

    private final int mask;
    private final int width;
    private final int minSectionY;
    private final int height;
    private final AtomicReferenceArray<Cell> cells;
    /** Counts the changes (render thread): a line traced at the same count need not be traced again. */
    private int version;
    /** Counts the changes that took an opaque block away: what was hidden before one may be in view now. */
    private int opened;

    public SightGrid(int radius, int minSectionY, int height) {
        int size = Integer.highestOneBit(Math.max(1, radius * 2 + 2)) << 1;
        this.width = size;
        this.mask = size - 1;
        this.minSectionY = minSectionY;
        this.height = height;
        this.cells = new AtomicReferenceArray<>(size * size * height);
    }

    /** Sections on each side. */
    public int width() {
        return width;
    }

    public int version() {
        return version;
    }

    public int opened() {
        return opened;
    }

    /** Whether a block that was opaque no longer is. */
    private static boolean opens(long[] before, long[] after) {
        if (before == null) {
            return false;
        }
        for (int i = 0; i < before.length; i++) {
            if ((before[i] & (after == null ? -1L : ~after[i])) != 0L) {
                return true;
            }
        }
        return false;
    }

    /** Sets a bit in a section's map of opaque blocks, 64 longs; coordinates may be the world's. */
    public static void setOpaque(long[] opaque, int x, int y, int z) {
        opaque[(y & 15) << 2 | (z & 15) >> 2] |= 1L << ((z & 3) << 4 | x & 15);
    }

    public void put(int x, int y, int z, long[] opaque) {
        int index = index(x, y, z);
        if (index >= 0) {
            Cell old = cells.get(index);
            if (old == null || old.x != x || old.z != z || !java.util.Arrays.equals(old.opaque, opaque)) {
                cells.set(index, new Cell(x, y, z, opaque));
                version++;
                if (old != null && old.x == x && old.z == z && opens(old.opaque, opaque)) {
                    opened++;
                }
            }
        }
    }

    public void remove(int x, int y, int z) {
        int index = index(x, y, z);
        Cell cell = index < 0 ? null : cells.get(index);
        if (cell != null && cell.x == x && cell.z == z) {
            cells.set(index, null);
            version++;
        }
    }

    boolean inWorld(int sectionY) {
        return sectionY >= minSectionY && sectionY < minSectionY + height;
    }

    /** Null when nothing is known of it. Ask {@link #inWorld} first: there is nothing above and below the world. */
    Cell get(int x, int y, int z) {
        int index = index(x, y, z);
        Cell cell = index < 0 ? null : cells.get(index);
        return cell != null && cell.x == x && cell.z == z ? cell : null;
    }

    public boolean opaqueAt(int blockX, int blockY, int blockZ) {
        Cell cell = get(blockX >> 4, blockY >> 4, blockZ >> 4);
        return cell != null && cell.opaqueAt(blockX, blockY, blockZ);
    }

    private int index(int x, int y, int z) {
        return inWorld(y) ? ((x & mask) * width + (z & mask)) * height + y - minSectionY : -1;
    }
}
