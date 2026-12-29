package com.NiceMan9018.AetherionCore.aetherion_core.world.camera;

import com.NiceMan9018.AetherionCore.aetherion_core.api.viewport.PortalShape;
import com.NiceMan9018.AetherionCore.aetherion_core.api.viewport.PortalTransform;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaternionf;
import org.joml.Vector4d;

/**
 * The camera used to render a secondary world: the player's camera carried through the portal.
 * Mutable and reused per context, so per-frame updates allocate nothing beyond the Vec3s
 * vanilla's Camera already hands out.
 */
public final class VirtualCamera {
    private Vec3 position = Vec3.ZERO;
    private final Quaternionf rotation = new Quaternionf();
    /** Plane (a, b, c, d) in B space; geometry with a·x + b·y + c·z + d < 0 lies behind the exit and is clipped. */
    private final Vector4d clipPlane = new Vector4d();

    public void update(Vec3 viewerPosition, Quaternionf viewerRotation, PortalShape shape, PortalTransform transform) {
        position = transform.applyToPosition(viewerPosition);
        transform.applyToRotation(viewerRotation, rotation);

        if (shape instanceof PortalShape.Around) {
            clipPlane.set(0.0, 0.0, 0.0, 1.0); // the camera is in this world: nothing of it is behind the exit
            return;
        }
        // The exit plane faces away from the viewer on the B side, so flip the A-side normal.
        Vec3 exitNormal = transform.applyToDirection(shape.normal()).scale(-1.0);
        Vec3 exitCenter = transform.applyToPosition(shape.center());
        clipPlane.set(exitNormal.x, exitNormal.y, exitNormal.z, -exitNormal.dot(exitCenter));
    }

    public Vec3 position() {
        return position;
    }

    public Quaternionf rotation() {
        return rotation;
    }

    public Vector4d clipPlane() {
        return clipPlane;
    }
}
