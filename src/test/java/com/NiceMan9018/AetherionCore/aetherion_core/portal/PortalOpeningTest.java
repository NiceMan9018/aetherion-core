package com.NiceMan9018.AetherionCore.aetherion_core.portal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.NiceMan9018.AetherionCore.aetherion_core.api.viewport.PortalShape;
import net.minecraft.world.phys.Vec3;
import org.joml.FrustumIntersection;
import org.joml.Matrix4f;
import org.junit.jupiter.api.Test;

/** Everything a ray through the opening can hit stays; what is far beside it goes. */
class PortalOpeningTest {
    private final Matrix4f projection = new Matrix4f().perspective((float) Math.toRadians(70.0), 16.0F / 9.0F, 0.05F, 1000.0F);
    private final Matrix4f view = new Matrix4f(); // looking along -z

    private static PortalShape.Rect portal(double x, double z) {
        return new PortalShape.Rect(new Vec3(x, 0.0, z), new Vec3(0.0, 0.0, 1.0), new Vec3(0.0, 1.0, 0.0), 2.0, 3.0);
    }

    private FrustumIntersection through(PortalShape.Rect rect) {
        PortalOpening.Bounds bounds = PortalOpening.onScreen(rect, Vec3.ZERO, view, projection);
        return new FrustumIntersection(new Matrix4f(PortalOpening.crop(projection, bounds, 0.0F)).mul(view));
    }

    @Test
    void keepsWhatShowsAndDropsTheRest() {
        FrustumIntersection seen = through(portal(0.0, -10.0));
        for (double x = -0.99; x <= 0.99; x += 0.33) {
            for (double y = -1.49; y <= 1.49; y += 0.33) {
                for (float far : new float[] {1.0F, 5.0F, 30.0F}) {
                    assertTrue(seen.testPoint((float) x * far, (float) y * far, -10.0F * far));
                }
            }
        }
        assertFalse(seen.testPoint(5.0F, 0.0F, -20.0F));
        assertFalse(seen.testPoint(0.0F, 20.0F, -20.0F));
    }

    @Test
    void coversTheScreenWhenTheCameraIsInTheOpening() {
        PortalOpening.Bounds bounds = PortalOpening.onScreen(portal(0.0, -0.1), Vec3.ZERO, view, projection);
        assertEquals(new PortalOpening.Bounds(-1.0F, -1.0F, 1.0F, 1.0F), bounds);
    }

    /** A portal that reaches behind the camera: the part before it still counts up to the edge of the screen. */
    @Test
    void cutsWhatIsBehindTheCamera() {
        PortalShape.Rect beside = new PortalShape.Rect(new Vec3(1.0, 0.0, 0.0), new Vec3(-1.0, 0.0, 0.0), new Vec3(0.0, 1.0, 0.0), 10.0, 3.0);
        PortalOpening.Bounds bounds = PortalOpening.onScreen(beside, Vec3.ZERO, view, projection);
        assertEquals(1.0F, bounds.maxX(), 1.0E-4F);
        assertTrue(bounds.minX() > 0.0F && bounds.minX() < 0.3F, bounds.toString());
        assertTrue(through(beside).testPoint(1.0F, 0.0F, -3.0F));
    }

    private static double[] at(float[] outline, int i) {
        return new double[] {-outline[i * 3], outline[i * 3 + 1]}; // the rectangle's right is normal x up: -x here
    }

    @Test
    void wholeOpeningIsTheRectangle() {
        float[] outline = PortalOpening.outline(portal(0.0, -10.0), Vec3.ZERO, 1.0F);
        assertEquals(12, outline.length);
        assertEquals(1.0F, outline[0], 1.0E-6F);
        assertEquals(-1.5F, outline[1], 1.0E-6F);
        assertEquals(-1.0F, outline[6], 1.0E-6F);
        assertEquals(1.5F, outline[7], 1.0E-6F);
    }

    /** Grows from the middle, stays within the frame, turns one way all around (so it can be drawn as a fan) and ends as the whole rectangle. */
    @Test
    void growsFromTheMiddle() {
        double before = 0.0;
        for (int step = 1; step <= 100; step++) {
            float[] outline = PortalOpening.outline(portal(0.0, -10.0), Vec3.ZERO, step == 100 ? 0.9999F : step / 100.0F);
            int n = outline.length / 3;
            assertTrue(n <= PortalProgram.MAX_CORNERS);
            double area = 0.0;
            for (int i = 0; i < n; i++) {
                double[] a = at(outline, i);
                double[] b = at(outline, (i + 1) % n);
                double[] c = at(outline, (i + 2) % n);
                assertTrue(Math.abs(a[0]) <= 1.0 + 1.0E-6 && Math.abs(a[1]) <= 1.5 + 1.0E-6);
                assertTrue((b[0] - a[0]) * (c[1] - b[1]) - (b[1] - a[1]) * (c[0] - b[0]) > -1.0E-6, "bent inwards at " + step);
                area += (a[0] * b[1] - b[0] * a[1]) * 0.5;
            }
            assertTrue(area > before, "smaller at " + step);
            before = area;
        }
        assertEquals(6.0, before, 0.01);
    }
}
