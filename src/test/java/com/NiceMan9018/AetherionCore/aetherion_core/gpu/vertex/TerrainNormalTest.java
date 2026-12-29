package com.NiceMan9018.AetherionCore.aetherion_core.gpu.vertex;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** The 12-bit normal of slanted quads, read back the way {@code vertex.glsl} does it. */
class TerrainNormalTest {
    private static double[] decode(int flags) {
        double x = (flags >> 4 & 63) / 31.0 - 1.0;
        double y = (flags >> 10 & 63) / 31.0 - 1.0;
        double z = 1.0 - Math.abs(x) - Math.abs(y);
        double t = Math.max(-z, 0.0);
        x += x >= 0.0 ? -t : t;
        y += y >= 0.0 ? -t : t;
        double length = Math.sqrt(x * x + y * y + z * z);
        return new double[] {x / length, y / length, z / length};
    }

    @Test
    void staysWithinFourDegreesAndSixteenBits() {
        for (int i = 0; i < 4000; i++) { // evenly over the sphere
            double y = 1.0 - (i + 0.5) / 2000.0;
            double around = i * Math.PI * (3.0 - Math.sqrt(5.0));
            double r = Math.sqrt(1.0 - y * y);
            double x = Math.cos(around) * r;
            double z = Math.sin(around) * r;
            int flags = TerrainFormat.encodeNormal((float) x, (float) y, (float) z);
            assertEquals(0, flags & ~0xFFF0);
            double[] back = decode(flags);
            double cos = back[0] * x + back[1] * y + back[2] * z;
            assertTrue(cos > Math.cos(Math.toRadians(4.0)), () -> "off by " + Math.toDegrees(Math.acos(Math.min(cos, 1.0))));
        }
    }

    /** The height in the block has the four highest bits to itself. */
    @Test
    void heightsLeaveTheMaterialAlone() {
        assertEquals(0, TerrainFormat.encodeHeight(0.0F));
        assertEquals(0xF000, TerrainFormat.encodeHeight(1.0F));
        assertEquals(0, TerrainFormat.encodeHeight(-0.3F));
        assertEquals(0xF000, TerrainFormat.encodeHeight(1.4F));
        for (float height = 0.0F; height <= 1.0F; height += 0.01F) {
            int bits = TerrainFormat.encodeHeight(height);
            assertEquals(0, bits & ~0xF000);
            assertEquals(height, (bits >> 12) / 15.0F, 1.0F / 29.0F);
        }
    }

    @Test
    void axesAndTheDiagonalsOfPlantsAreExact() {
        float d = (float) Math.sqrt(0.5);
        float[][] exact = {{1, 0, 0}, {-1, 0, 0}, {0, 1, 0}, {0, -1, 0}, {0, 0, 1}, {0, 0, -1}};
        for (float[] n : exact) {
            double[] back = decode(TerrainFormat.encodeNormal(n[0], n[1], n[2]));
            for (int i = 0; i < 3; i++) {
                assertEquals(n[i], back[i], 1.0E-6);
            }
        }
        double[] plant = decode(TerrainFormat.encodeNormal(d, 0.0F, -d));
        assertEquals(0.0, plant[1], 0.04);
        assertTrue(plant[0] > 0.0 && plant[2] < 0.0);
    }
}
