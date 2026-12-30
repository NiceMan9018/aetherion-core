package com.NiceMan9018.AetherionCore.aetherion_core.chunk.graph;

import java.util.Arrays;

/**
 * The open space the camera is in, block by block, within the 27 sections around it. A sightline leaves those sections
 * only through a place this space reaches, so the search goes on from there and not through the walls of a closed
 * room (2026-12-30: 334 sections were drawn from inside one). Rows of 48 blocks are filled at once, one bit each.
 */
public final class CameraSpace {
    private static final int SIZE = 48;
    private static final long FULL = (1L << SIZE) - 1L;

    /** The full opaque blocks of a section, laid out as in {@code SightGrid}. */
    public interface Blocks {
        /** Null when it has none, or when nothing is known of it: both are see-through. */
        long[] opaque(int x, int y, int z);
    }

    private final long[] open = new long[SIZE * SIZE];
    private final long[] reached = new long[SIZE * SIZE];
    private final int[] stack = new int[SIZE * SIZE];
    private final boolean[] waiting = new boolean[SIZE * SIZE];
    /** Per section around the camera (x, y, z from 0 to 2) the faces the space goes out by, in the search's face order. */
    private final byte[] exits = new byte[27];
    private boolean valid;
    private int minX;
    private int minY;
    private int minZ;
    private int eyeX;
    private int eyeY;
    private int eyeZ;

    /** Nothing is known: the sections around the camera are all see-through. */
    public void clear() {
        valid = false;
    }

    /** Fills from the eye's block. It is usually in the middle section, but may still be in one beside it. */
    public void fill(int sectionX, int sectionY, int sectionZ, int eyeX, int eyeY, int eyeZ, Blocks blocks) {
        minX = (sectionX - 1) << 4;
        minY = (sectionY - 1) << 4;
        minZ = (sectionZ - 1) << 4;
        this.eyeX = eyeX;
        this.eyeY = eyeY;
        this.eyeZ = eyeZ;
        valid = false;
        int x = eyeX - minX, y = eyeY - minY, z = eyeZ - minZ;
        if (x < 0 || y < 0 || z < 0 || x >= SIZE || y >= SIZE || z >= SIZE) {
            return;
        }
        Arrays.fill(open, FULL);
        for (int sy = 0; sy < 3; sy++) {
            for (int sz = 0; sz < 3; sz++) {
                for (int sx = 0; sx < 3; sx++) {
                    long[] opaque = blocks.opaque(sectionX - 1 + sx, sectionY - 1 + sy, sectionZ - 1 + sz);
                    if (opaque == null) {
                        continue;
                    }
                    for (int by = 0; by < 16; by++) {
                        for (int bz = 0; bz < 16; bz++) {
                            long row = opaque[by << 2 | bz >> 2] >>> ((bz & 3) << 4) & 0xFFFFL;
                            open[((sy << 4) + by) * SIZE + (sz << 4) + bz] &= ~(row << (sx << 4));
                        }
                    }
                }
            }
        }
        int start = y * SIZE + z;
        if ((open[start] >>> x & 1L) == 0L) {
            return; // the eye is in a block
        }
        Arrays.fill(reached, 0L);
        reached[start] = 1L << x;
        int size = 0;
        stack[size++] = start;
        waiting[start] = true;
        while (size > 0) {
            int row = stack[--size];
            waiting[row] = false;
            long bits = reached[row], free = open[row];
            for (long more = (bits | bits << 1 | bits >>> 1) & free; more != bits; more = (bits | bits << 1 | bits >>> 1) & free) {
                bits = more;
            }
            reached[row] = bits;
            int ry = row / SIZE, rz = row % SIZE;
            for (int side = 0; side < 4; side++) {
                int next = switch (side) {
                    case 0 -> ry > 0 ? row - SIZE : -1;
                    case 1 -> ry < SIZE - 1 ? row + SIZE : -1;
                    case 2 -> rz > 0 ? row - 1 : -1;
                    default -> rz < SIZE - 1 ? row + 1 : -1;
                };
                if (next >= 0 && (bits & open[next] & ~reached[next]) != 0L) {
                    reached[next] |= bits & open[next];
                    if (!waiting[next]) {
                        waiting[next] = true;
                        stack[size++] = next;
                    }
                }
            }
        }
        for (int sy = 0; sy < 3; sy++) {
            for (int sz = 0; sz < 3; sz++) {
                for (int sx = 0; sx < 3; sx++) {
                    exits[(sy * 3 + sz) * 3 + sx] = exitsOf(sx, sy, sz);
                }
            }
        }
        valid = true;
    }

    private byte exitsOf(int sx, int sy, int sz) {
        long lane = 0xFFFFL << (sx << 4), west = 1L << (sx << 4), east = 1L << (sx << 4) + 15;
        int faces = 0;
        for (int i = 0; i < 16; i++) {
            faces |= (row(sy, 0, sz, i) & lane) != 0L ? 1 : 0;
            faces |= (row(sy, 15, sz, i) & lane) != 0L ? 1 << 1 : 0;
            faces |= (row(sy, i, sz, 0) & lane) != 0L ? 1 << 2 : 0;
            faces |= (row(sy, i, sz, 15) & lane) != 0L ? 1 << 3 : 0;
            for (int j = 0; j < 16; j++) {
                long row = row(sy, i, sz, j);
                faces |= (row & west) != 0L ? 1 << 4 : 0;
                faces |= (row & east) != 0L ? 1 << 5 : 0;
            }
        }
        return (byte) faces;
    }

    private long row(int sy, int y, int sz, int z) {
        return reached[((sy << 4) + y) * SIZE + (sz << 4) + z];
    }

    public boolean valid() {
        return valid;
    }

    /** The faces (search order: down, up, north, south, west, east) by which the space leaves a section beside the camera's. */
    public int exits(int dx, int dy, int dz) {
        return exits[((dy + 1) * 3 + dz + 1) * 3 + dx + 1];
    }

    /** Whether what was filled holds for an eye in this block: the same space, or still the block that could not be filled from. */
    public boolean holds(int x, int y, int z) {
        if (x == eyeX && y == eyeY && z == eyeZ) {
            return true;
        }
        int bx = x - minX, by = y - minY, bz = z - minZ;
        return valid && bx >= 0 && by >= 0 && bz >= 0 && bx < SIZE && by < SIZE && bz < SIZE
                && (reached[by * SIZE + bz] >>> bx & 1L) != 0L;
    }

    public void copyFrom(CameraSpace other) {
        valid = other.valid;
        minX = other.minX;
        minY = other.minY;
        minZ = other.minZ;
        eyeX = other.eyeX;
        eyeY = other.eyeY;
        eyeZ = other.eyeZ;
        System.arraycopy(other.reached, 0, reached, 0, reached.length);
        System.arraycopy(other.exits, 0, exits, 0, exits.length);
    }
}
