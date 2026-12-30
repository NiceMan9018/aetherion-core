package com.NiceMan9018.AetherionCore.aetherion_core.sight;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class SightCullingTest {
    private static final class Thing implements SightTarget {
        private SightCulling.State state;

        @Override
        public SightCulling.State aetherion$sight() {
            return state;
        }

        @Override
        public void aetherion$setSight(SightCulling.State state) {
            this.state = state;
        }
    }

    private final SightGrid grid = new SightGrid(4, 0, 4);
    private final SightCulling culling = new SightCulling();
    private final Thing thing = new Thing();

    /** A wall across the section at z = 8, less the blocks of this column. */
    private void wall(int without) {
        long[] opaque = new long[64];
        for (int x = 0; x < 16; x++) {
            for (int y = 0; y < 16; y++) {
                if (x != without) {
                    SightGrid.setOpaque(opaque, x, y, 8);
                }
            }
        }
        grid.put(0, 0, 0, opaque);
    }

    private void begin() {
        culling.beginFrame(grid, 8.5, 5.5, 2.5, true);
    }

    private boolean hidden() {
        return culling.hidden(thing, 8.0, 5.0, 12.0, 9.0, 6.0, 13.0);
    }

    private void untilHidden() throws InterruptedException {
        for (int i = 0; i < 400; i++) {
            begin();
            if (hidden()) {
                return;
            }
            Thread.sleep(5);
        }
        throw new AssertionError("never hidden behind the wall");
    }

    @Test
    void brokenWallHidesNothingAnyMore() throws InterruptedException {
        for (int x = -1; x <= 1; x++) {
            for (int z = -1; z <= 1; z++) {
                grid.put(x, 0, z, null); // known, and air
            }
        }
        wallAround();
        untilHidden();
        wall(8);
        assertFalse(hidden(), "in the very frame the wall opens");
        for (int i = 0; i < 20; i++) {
            begin();
            assertFalse(hidden(), "and in those after it");
            Thread.sleep(2);
        }
        wall(-1);
        untilHidden();
    }

    @Test
    void aNewBlockKeepsItHidden() throws InterruptedException {
        wallAround();
        untilHidden();
        long[] more = new long[64];
        SightGrid.setOpaque(more, 3, 3, 3);
        grid.put(2, 2, 2, more);
        assertTrue(hidden(), "nothing opened");
    }

    /** Sections above, below and beside are solid, so that the only way is through the wall's section. */
    private void wallAround() {
        long[] solid = new long[64];
        java.util.Arrays.fill(solid, -1L);
        for (int x = -1; x <= 1; x++) {
            for (int y = 0; y <= 1; y++) {
                if (x != 0 || y != 0) {
                    grid.put(x, y, 0, solid);
                }
            }
        }
        wall(-1);
    }
}
