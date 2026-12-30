package com.NiceMan9018.AetherionCore.aetherion_core.gpu.vertex;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Random;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.junit.jupiter.api.Test;

class BackFaceTest {
    /** Counter-clockwise seen from +z. */
    private static float[] quad(Matrix4f m) {
        float[][] corners = {{-0.5F, -0.5F}, {0.5F, -0.5F}, {0.5F, 0.5F}, {-0.5F, 0.5F}};
        float[] c = new float[12];
        for (int i = 0; i < 4; i++) {
            Vector3f p = m.transformPosition(corners[i][0], corners[i][1], 0.0F, new Vector3f());
            c[i * 3] = p.x;
            c[i * 3 + 1] = p.y;
            c[i * 3 + 2] = p.z;
        }
        return c;
    }

    @Test
    void frontStaysBackGoes() {
        assertFalse(FastQuadWriter.behind(quad(new Matrix4f().translation(0, 0, -5))));
        assertTrue(FastQuadWriter.behind(quad(new Matrix4f().translation(0, 0, 5))));
        assertFalse(FastQuadWriter.behind(quad(new Matrix4f().translation(0, 0, 0.1F))), "too close to be sure");
        assertTrue(FastQuadWriter.behind(quad(new Matrix4f().translation(0, 0, -5).scale(-1, 1, 1))), "mirrored: its winding turns round");
        assertFalse(FastQuadWriter.behind(new float[12]), "no area, no side");
    }

    /** What is left out is never a face the driver would draw, also with the eye moved as view bobbing does. */
    @Test
    void neverLeavesOutWhatTheDriverDraws() {
        Random random = new Random(7);
        int left = 0;
        for (int i = 0; i < 200_000; i++) {
            float[] c = quad(new Matrix4f().translation(random.nextFloat(-8, 8), random.nextFloat(-8, 8), random.nextFloat(-8, 8))
                    .rotateXYZ(random.nextFloat(7), random.nextFloat(7), random.nextFloat(7)).scale(random.nextFloat(0.05F, 2)));
            if (!FastQuadWriter.behind(c)) {
                continue;
            }
            left++;
            Vector3f eye = new Vector3f(random.nextFloat(-0.1F, 0.1F), random.nextFloat(-0.1F, 0.1F), random.nextFloat(-0.1F, 0.1F));
            // The driver's test: the sign of the triangle's area seen from the eye.
            for (int[] t : new int[][] {{0, 1, 2}, {0, 2, 3}}) {
                Vector3f a = corner(c, t[0]).sub(eye), b = corner(c, t[1]).sub(eye), d = corner(c, t[2]).sub(eye);
                assertTrue(a.dot(b.cross(d, new Vector3f())) > 0.0F, "a face the driver draws was left out");
            }
        }
        assertTrue(left > 80_000, left + " left out");
    }

    private static Vector3f corner(float[] c, int i) {
        return new Vector3f(c[i * 3], c[i * 3 + 1], c[i * 3 + 2]);
    }
}
