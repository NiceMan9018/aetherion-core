package com.NiceMan9018.AetherionCore.aetherion_core.chunk.compile;

import java.util.Arrays;
import javax.annotation.Nullable;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;

/**
 * What meshing one section asks its blocks and those around it, each answered once: a block is asked for by itself,
 * by up to six neighbours and by the corners of smooth lighting, and vanilla's own light cache holds only 100 blocks,
 * fewer than one layer of a section. The region a section is meshed from is a copy, so the answers cannot change.
 * One mesh worker's.
 */
public final class SectionCells {
    private static final int SIZE = 18;
    private static final int UNKNOWN = Integer.MIN_VALUE;

    /** Implemented by {@code RenderChunkRegion} (mixin). */
    public interface Holder {
        @Nullable
        SectionCells aetherion$cells();

        void aetherion$setCells(@Nullable SectionCells cells);
    }

    private int minX;
    private int minY;
    private int minZ;
    public final BlockState[] states = new BlockState[SIZE * SIZE * SIZE];
    public final int[] light = new int[SIZE * SIZE * SIZE];
    public final float[] shade = new float[SIZE * SIZE * SIZE];

    void begin(int originX, int originY, int originZ) {
        minX = originX - 1;
        minY = originY - 1;
        minZ = originZ - 1;
        Arrays.fill(states, null);
        Arrays.fill(light, UNKNOWN);
        Arrays.fill(shade, Float.NaN);
    }

    /** Index of a block, or -1 when it is not in the section or next to it. */
    public int index(BlockPos pos) {
        int x = pos.getX() - minX, y = pos.getY() - minY, z = pos.getZ() - minZ;
        return (x | y | z) >= 0 && x < SIZE && y < SIZE && z < SIZE ? (y * SIZE + z) * SIZE + x : -1;
    }

    public static boolean known(int light) {
        return light != UNKNOWN;
    }
}
