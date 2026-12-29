package com.NiceMan9018.AetherionCore.aetherion_core.shader.pipeline;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.world.phys.AABB;
import org.joml.Matrix4f;
import org.junit.jupiter.api.Test;

class CasterFrustumTest {
    /** Vanilla's frustum with the shadow map's sides: in the map, past its near plane, and beside it. */
    @Test
    void onlyTheSidesOfTheShadowMapCount() {
        Matrix4f projection = new Matrix4f().ortho(-192, 192, -192, 192, -100.05F, 156.0F);
        Frustum frustum = new Frustum(new Matrix4f(), ShadowEntities.CasterFrustum.sides(projection));
        frustum.prepare(0.0, 0.0, 0.0);
        assertTrue(frustum.isVisible(box(10, 0, -20)), "inside the map");
        assertTrue(frustum.isVisible(box(10, 0, 250)), "past the near plane, toward the light");
        assertFalse(frustum.isVisible(box(250, 0, -20)), "beside the map");
    }

    private static AABB box(double x, double y, double z) {
        return new AABB(x, y, z, x + 1, y + 1, z + 1);
    }
}
