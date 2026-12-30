package com.NiceMan9018.AetherionCore.aetherion_core.chunk.graph;

import static org.junit.jupiter.api.Assertions.*;

import com.NiceMan9018.AetherionCore.aetherion_core.sight.SightGrid;
import java.util.ArrayDeque;
import java.util.Random;
import org.junit.jupiter.api.Test;

class CameraSpaceTest {
    private final long[][] maps = new long[27][];

    private void block(int x, int y, int z) {
        int at = ((y >> 4) * 3 + (z >> 4)) * 3 + (x >> 4);
        if (maps[at] == null) {
            maps[at] = new long[64];
        }
        SightGrid.setOpaque(maps[at], x, y, z);
    }

    /** The middle section is 1, 1, 1: blocks 0 to 47 are around it. */
    private CameraSpace fill(int x, int y, int z) {
        CameraSpace space = new CameraSpace();
        space.fill(1, 1, 1, x, y, z, (sx, sy, sz) -> maps[(sy * 3 + sz) * 3 + sx]);
        return space;
    }

    private void room(int from, int to) {
        for (int x = from; x <= to; x++) {
            for (int y = from; y <= to; y++) {
                for (int z = from; z <= to; z++) {
                    if (x == from || x == to || y == from || y == to || z == from || z == to) {
                        block(x, y, z);
                    }
                }
            }
        }
    }

    @Test
    void closedRoomHasNoWayOut() {
        room(18, 28);
        CameraSpace space = fill(22, 22, 22);
        assertTrue(space.valid());
        for (int i = 0; i < 27; i++) {
            assertEquals(0, space.exits(i % 3 - 1, i / 9 - 1, i / 3 % 3 - 1));
        }
        assertTrue(space.holds(27, 27, 27));
        assertFalse(space.holds(30, 22, 22), "outside the room");
        assertFalse(space.holds(28, 22, 22), "in its wall");
        assertEquals(0x3F, fill(30, 22, 22).exits(0, 0, 0), "from outside all is open");
    }

    @Test
    void unknownAndEmptyAreOpen() {
        CameraSpace space = fill(20, 20, 20);
        for (int i = 0; i < 27; i++) {
            assertEquals(0x3F, space.exits(i % 3 - 1, i / 9 - 1, i / 3 % 3 - 1));
        }
    }

    @Test
    void eyeInABlockIsNotFilledAgainUntilItMoves() {
        block(20, 20, 20);
        CameraSpace space = fill(20, 20, 20);
        assertFalse(space.valid());
        assertTrue(space.holds(20, 20, 20));
        assertFalse(space.holds(21, 20, 20));
    }

    @Test
    void sameAsBlockByBlock() {
        Random random = new Random(7);
        for (int round = 0; round < 25; round++) {
            boolean[] solid = new boolean[48 * 48 * 48];
            java.util.Arrays.fill(maps, null);
            double share = 0.3 + random.nextDouble() * 0.45;
            for (int i = 0; i < solid.length; i++) {
                if (random.nextDouble() < share && i != index(22, 21, 23)) {
                    solid[i] = true;
                    block(i % 48, i / 2304, i / 48 % 48);
                }
            }
            boolean[] seen = new boolean[solid.length];
            ArrayDeque<Integer> queue = new ArrayDeque<>();
            queue.add(index(22, 21, 23));
            seen[index(22, 21, 23)] = true;
            while (!queue.isEmpty()) {
                int at = queue.poll(), x = at % 48, y = at / 2304, z = at / 48 % 48;
                int[][] next = {{x, y - 1, z}, {x, y + 1, z}, {x, y, z - 1}, {x, y, z + 1}, {x - 1, y, z}, {x + 1, y, z}};
                for (int[] n : next) {
                    if (n[0] >= 0 && n[1] >= 0 && n[2] >= 0 && n[0] < 48 && n[1] < 48 && n[2] < 48 && !solid[index(n[0], n[1], n[2])]
                            && !seen[index(n[0], n[1], n[2])]) {
                        seen[index(n[0], n[1], n[2])] = true;
                        queue.add(index(n[0], n[1], n[2]));
                    }
                }
            }
            CameraSpace space = fill(22, 21, 23);
            int[] exits = new int[27];
            for (int i = 0; i < seen.length; i++) {
                int x = i % 48, y = i / 2304, z = i / 48 % 48;
                assertEquals(seen[i], space.holds(x, y, z));
                if (seen[i]) {
                    exits[(y / 16 * 3 + z / 16) * 3 + x / 16] |= (y % 16 == 0 ? 1 : 0) | (y % 16 == 15 ? 2 : 0) | (z % 16 == 0 ? 4 : 0)
                            | (z % 16 == 15 ? 8 : 0) | (x % 16 == 0 ? 16 : 0) | (x % 16 == 15 ? 32 : 0);
                }
            }
            for (int i = 0; i < 27; i++) {
                assertEquals(exits[i], space.exits(i % 3 - 1, i / 9 - 1, i / 3 % 3 - 1), "section " + i);
            }
        }
    }

    private static int index(int x, int y, int z) {
        return (y * 48 + z) * 48 + x;
    }

    @Test
    void speed() {
        for (int x = 0; x < 48; x++) {
            for (int z = 0; z < 48; z++) {
                for (int y = 0; y < 18 + (x * 7 + z * 5) % 6; y++) {
                    block(x, y, z);
                }
            }
        }
        long best = Long.MAX_VALUE;
        for (int i = 0; i < 300; i++) {
            long start = System.nanoTime();
            assertTrue(fill(20, 30, 20).valid());
            best = Math.min(best, System.nanoTime() - start);
        }
        System.out.println("camera space: " + best / 1000 + " us");
    }
}
