package com.NiceMan9018.AetherionCore.aetherion_core.shader.geometry;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class DrawIdRunsTest {
    private static final int NONE = -1;

    private static void cow(DrawIdRuns runs, int from, int to, int id) {
        runs.mark(from, id, NONE, NONE, 0);
        runs.mark(to, NONE, NONE, NONE, 0);
    }

    @Test
    void aHerdOfOneMobIsOneRun() {
        DrawIdRuns runs = new DrawIdRuns();
        runs.mark(0, NONE, NONE, NONE, 0);
        cow(runs, 0, 216, 50003);
        cow(runs, 216, 432, 50003);
        assertEquals(2, runs.runs()); // the herd, and what follows it
        assertTrue(runs.uniform(432));
        assertFalse(runs.uniform(433), "a vertex after the herd has no ids");
    }

    @Test
    void differentIdsStayApart() {
        DrawIdRuns mobs = new DrawIdRuns();
        cow(mobs, 0, 216, 50003);
        cow(mobs, 216, 432, 50004);
        assertFalse(mobs.uniform(432));

        DrawIdRuns hurt = new DrawIdRuns();
        hurt.mark(0, 50003, NONE, NONE, 0);
        hurt.mark(216, 50003, NONE, NONE, 0xFF000099);
        assertFalse(hurt.uniform(432), "the hurt colour differs");
    }

    @Test
    void verticesBeforeTheFirstRunHaveNoIds() {
        DrawIdRuns runs = new DrawIdRuns();
        runs.mark(4, 50003, NONE, NONE, 0);
        assertFalse(runs.uniform(8));
        assertFalse(new DrawIdRuns().uniform(8));
    }
}
