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
}
