package com.NiceMan9018.AetherionCore.aetherion_core.particle;

/** Particle culling P.5: the distance of the N-th nearest particle (no game classes: unit-tested). */
public final class ParticleBudget {
    private ParticleBudget() {
    }

    /**
     * The {@code k}-th smallest (0-based) of the first {@code n} values, by quickselect in place (the
     * order of {@code values} changes). Expected time linear in {@code n}.
     */
    public static float kthSmallest(float[] values, int n, int k) {
        if (k < 0 || k >= n) {
            throw new IllegalArgumentException("k " + k + " outside 0.." + (n - 1));
        }
        int left = 0;
        int right = n - 1;
        while (left < right) {
            float pivot = values[(left + right) >>> 1];
            int i = left;
            int j = right;
            while (i <= j) {
                while (values[i] < pivot) {
                    i++;
                }
                while (values[j] > pivot) {
                    j--;
                }
                if (i <= j) {
                    float t = values[i];
                    values[i] = values[j];
                    values[j] = t;
                    i++;
                    j--;
                }
            }
            if (k <= j) {
                right = j;
            } else if (k >= i) {
                left = i;
            } else {
                return values[k];
            }
        }
        return values[k];
    }
}
