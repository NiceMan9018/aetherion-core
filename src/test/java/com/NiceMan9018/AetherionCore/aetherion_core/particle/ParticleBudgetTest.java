package com.NiceMan9018.AetherionCore.aetherion_core.particle;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.Arrays;
import java.util.Random;
import org.junit.jupiter.api.Test;

class ParticleBudgetTest {
    @Test
    void matchesSortingOnRandomValues() {
        Random random = new Random(7L);
        for (int trial = 0; trial < 200; trial++) {
            int n = 1 + random.nextInt(500);
            float[] values = new float[n + 10]; // only the first n count
            for (int i = 0; i < values.length; i++) {
                values[i] = random.nextInt(50) * 1.5F; // many ties
            }
            float[] sorted = Arrays.copyOf(values, n);
            Arrays.sort(sorted);
            int k = random.nextInt(n);
            assertEquals(sorted[k], ParticleBudget.kthSmallest(values, n, k));
        }
    }

    @Test
    void singleValueAndEnds() {
        assertEquals(3.0F, ParticleBudget.kthSmallest(new float[]{3.0F}, 1, 0));
        float[] values = {5.0F, 1.0F, 4.0F, 2.0F, 3.0F};
        assertEquals(1.0F, ParticleBudget.kthSmallest(values.clone(), 5, 0));
        assertEquals(5.0F, ParticleBudget.kthSmallest(values.clone(), 5, 4));
    }
}
