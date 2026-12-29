package com.NiceMan9018.AetherionCore.aetherion_core.compat.dh;

import com.seibel.distanthorizons.api.interfaces.override.rendering.IDhApiShadowCullingFrustum;
import com.seibel.distanthorizons.api.objects.math.DhApiMat4f;
import net.minecraft.client.Minecraft;
import net.minecraft.world.phys.Vec3;
import org.joml.FrustumIntersection;
import org.joml.Matrix4f;

/**
 * Which of DH's sections the shadow map can hold (DH.5). DH's own default draws all of them. The matrix
 * DH passes to {@link #update} has its clip planes replaced, which is wrong for a shadow projection:
 * the box is taken from the pack's own matrices.
 */
public final class DhShadowFrustum implements IDhApiShadowCullingFrustum {
    /** Sections of the last pass, for the self-test. */
    static int kept;
    static int culled;

    private final FrustumIntersection box = new FrustumIntersection();
    private int minY;
    private int maxY;
    private Vec3 camera = Vec3.ZERO;

    void prepare(Matrix4f modelView, Matrix4f projection) {
        box.set(new Matrix4f(projection).mul(modelView), false);
        camera = Minecraft.getInstance().gameRenderer.getMainCamera().getPosition();
        kept = 0;
        culled = 0;
    }

    @Override
    public void update(int minY, int maxY, DhApiMat4f worldViewProjection) {
        this.minY = minY;
        this.maxY = maxY;
    }

    @Override
    public boolean intersects(int x, int z, int width, int detail) {
        float x0 = (float) (x - camera.x);
        float z0 = (float) (z - camera.z);
        boolean in = box.testAab(x0, (float) (minY - camera.y), z0, x0 + width, (float) (maxY - camera.y), z0 + width);
        if (in) {
            kept++;
        } else {
            culled++;
        }
        return in;
    }
}
