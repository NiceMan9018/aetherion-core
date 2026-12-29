package com.NiceMan9018.AetherionCore.aetherion_core.api.viewport;

import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4d;
import org.joml.Matrix4dc;
import org.joml.Quaterniond;
import org.joml.Quaterniondc;
import org.joml.Quaternionf;
import org.joml.Vector3d;

/**
 * Rigid transform from the viewer's dimension (A) to the target dimension (B):
 * a rotation followed by a translation. Immutable.
 */
public final class PortalTransform {
    private final Matrix4d aToB;
    private final Quaterniond rotation;

    private PortalTransform(Matrix4dc aToB) {
        this.aToB = new Matrix4d(aToB);
        this.rotation = this.aToB.getNormalizedRotation(new Quaterniond());
    }

    /** {@code aToB} must be rigid (rotation + translation, no scale or shear). */
    public static PortalTransform of(Matrix4dc aToB) {
        if (!aToB.isAffine()) {
            throw new IllegalArgumentException("Portal transform must be affine");
        }
        return new PortalTransform(aToB);
    }

    /** Pure translation: a point at {@code from} in A appears at {@code to} in B. */
    public static PortalTransform translation(Vec3 from, Vec3 to) {
        return new PortalTransform(new Matrix4d().translation(to.x - from.x, to.y - from.y, to.z - from.z));
    }

    public Matrix4dc matrix() {
        return aToB;
    }

    /** The rotation part of the transform. */
    public Quaterniondc rotation() {
        return rotation;
    }

    public Vec3 applyToPosition(Vec3 a) {
        Vector3d v = aToB.transformPosition(new Vector3d(a.x, a.y, a.z));
        return new Vec3(v.x, v.y, v.z);
    }

    public Vec3 applyToDirection(Vec3 a) {
        Vector3d v = aToB.transformDirection(new Vector3d(a.x, a.y, a.z));
        return new Vec3(v.x, v.y, v.z);
    }

    /** Camera orientation in B for a camera with orientation {@code a} in A. */
    public Quaternionf applyToRotation(Quaternionf a, Quaternionf dest) {
        Quaterniond r = new Quaterniond(rotation).mul(a.x, a.y, a.z, a.w);
        return dest.set((float) r.x, (float) r.y, (float) r.z, (float) r.w);
    }
}
