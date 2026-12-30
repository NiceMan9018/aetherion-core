package com.NiceMan9018.AetherionCore.aetherion_core.sight;

import static org.junit.jupiter.api.Assertions.*;

import java.util.Random;
import org.junit.jupiter.api.Test;

class SightLinesTest {
    private final long[][] maps = new long[4 * 2 * 4][64];

    /** 64 x 32 x 64 blocks from -32, 0, -32; nothing known around them. */
    private SightGrid grid() {
        SightGrid grid = new SightGrid(4, 0, 2);
        for (int x = 0; x < 4; x++) {
            for (int y = 0; y < 2; y++) {
                for (int z = 0; z < 4; z++) {
                    grid.put(x - 2, y, z - 2, maps[(x * 2 + y) * 4 + z]);
                }
            }
        }
        return grid;
    }

    private void block(int x, int y, int z) {
        SightGrid.setOpaque(maps[(((x >> 4) + 2) * 2 + (y >> 4)) * 4 + (z >> 4) + 2], x, y, z);
    }

    private void wall(int x, int holeY, int holeZ) {
        for (int y = 0; y < 32; y++) {
            for (int z = -32; z < 32; z++) {
                if (y != holeY || z != holeZ) {
                    block(x, y, z);
                }
            }
        }
    }

    private static int pig(SightGrid grid, double x, double y, double z) {
        return SightLines.test(grid, 0.5, 5.6, 0.5, x - 0.45, y, z - 0.45, x + 0.45, y + 0.9, z + 0.45, 0);
    }

    @Test
    void wallHidesAndOpenGroundDoesNot() {
        assertNotEquals(SightLines.HIDDEN, pig(grid(), 12.5, 4, 0.5));
        wall(6, -1, -1);
        assertEquals(SightLines.HIDDEN, pig(grid(), 12.5, 4, 0.5));
        assertEquals(SightLines.HIDDEN, pig(grid(), 7.45, 4, 3.5), "right behind the wall");
        assertNotEquals(SightLines.HIDDEN, pig(grid(), 4.5, 4, 0.5), "before the wall");
    }

    @Test
    void oneBlockHoleInLineShows() {
        for (int wallX = 2; wallX < 11; wallX++) {
            for (long[] map : maps) {
                java.util.Arrays.fill(map, 0L);
            }
            wall(wallX, 5, 0);
            assertNotEquals(SightLines.HIDDEN, pig(grid(), 12.5, 5, 0.5), "wall at " + wallX);
            assertEquals(SightLines.HIDDEN, pig(grid(), 12.5, 5, 20.5), "far from the hole, wall at " + wallX);
        }
    }

    @Test
    void unknownIsNotAWall() {
        assertNotEquals(SightLines.HIDDEN, pig(grid(), 50.5, 4, 0.5));
        wall(6, -1, -1);
        SightGrid grid = grid();
        for (int z = -2; z < 2; z++) {
            grid.remove(0, 0, z);
        }
        assertNotEquals(SightLines.HIDDEN, pig(grid, 20.5, 4, 0.5));
    }

    @Test
    void farSectionInTheSamePlaceIsNotMistaken() {
        SightGrid grid = grid();
        assertNotNull(grid.get(0, 0, 0));
        grid.put(grid.width(), 0, 0, null);
        assertNull(grid.get(0, 0, 0));
        grid.remove(0, 0, 0); // the old one unloads later: the new one stays
        assertNotNull(grid.get(grid.width(), 0, 0));
    }

    @Test
    void versionCountsChangesOnly() {
        SightGrid grid = grid();
        int before = grid.version();
        grid.put(0, 0, 0, new long[64]);
        assertEquals(before, grid.version());
        long[] one = new long[64];
        SightGrid.setOpaque(one, 3, 4, 5);
        grid.put(0, 0, 0, one);
        assertEquals(before + 1, grid.version());
        assertTrue(grid.opaqueAt(3, 4, 5));
        assertFalse(grid.opaqueAt(5, 4, 3));
    }

    /** Against many fine lines in random caves: what is said to be hidden must not show more than a sliver. */
    @Test
    void hiddenThingsDoNotShow() {
        Random random = new Random(42);
        int hidden = 0, wrong = 0;
        for (int round = 0; round < 60; round++) {
            for (long[] map : maps) {
                java.util.Arrays.fill(map, 0L);
            }
            int blocks = 1500 + random.nextInt(20000);
            for (int i = 0; i < blocks; i++) {
                int x = random.nextInt(64) - 32, y = random.nextInt(32), z = random.nextInt(64) - 32;
                if (Math.abs(x) > 1 || Math.abs(z) > 1 || Math.abs(y - 5) > 1) {
                    block(x, y, z);
                }
            }
            SightGrid grid = grid();
            for (int i = 0; i < 40; i++) {
                double x = random.nextDouble() * 50 - 25, y = random.nextDouble() * 28 + 1, z = random.nextDouble() * 50 - 25;
                if (pig(grid, x, y, z) != SightLines.HIDDEN) {
                    continue;
                }
                hidden++;
                int seen = 0;
                for (int line = 0; line < 400; line++) {
                    double px = x + random.nextDouble() * 0.9 - 0.45, py = y + random.nextDouble() * 0.9, pz = z + random.nextDouble() * 0.9 - 0.45;
                    if (!grid.opaqueAt((int) Math.floor(px), (int) Math.floor(py), (int) Math.floor(pz))
                            && SightLines.open(grid, 0.5, 5.6, 0.5, px, py, pz)) {
                        seen++;
                    }
                }
                if (seen > 20) {
                    wrong++;
                }
            }
        }
        System.out.println("sight: " + hidden + " hidden, " + wrong + " of them show more than a twentieth");
        assertTrue(hidden > 200, "hidden " + hidden);
        assertTrue(wrong * 100 <= hidden, wrong + " of " + hidden);
    }
}
