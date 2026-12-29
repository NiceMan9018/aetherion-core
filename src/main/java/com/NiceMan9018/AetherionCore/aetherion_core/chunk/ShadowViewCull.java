package com.NiceMan9018.AetherionCore.aetherion_core.chunk;

import javax.annotation.Nullable;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.joml.Vector4f;

/**
 * Phase 9.2: which sections the shadow pass can skip because their shadow cannot fall inside the
 * camera's view. A section's shadow lies in the volume its box sweeps along the light's direction of
 * travel; the section is kept when that volume may cross the view.
 * The test is the usual conservative one, plane by plane: a box swept by {@code L·d} lies outside a
 * plane with inward normal {@code n} when {@code max(n·p + w) + L·max(0, n·d) < 0} over the box.
 * That test alone keeps boxes past the edges of the view, where the light enters by one plane and
 * leaves by another. So the outline of the view seen from the light counts too, as in Iris: one plane
 * along the light through each such edge.
 * <p>
 * Used twice: with a wider view (half angles {@value #TURN_DEGREES}° more, planes moved out by the reuse
 * slack) for the list of candidates, which is kept until the camera turns or zooms out further than
 * that ({@link #stale}), and with the view as it is to pick from that list whenever the view changes.
 * Coordinates are relative to the camera position passed boxes are relative to.
 */
public final class ShadowViewCull {
    static final float TURN_DEGREES = 10.0F;
    /**
     * How far a shadow is followed. Not the depth of the shadow map: packs squash depth in their shadow
     * program (Complementary: to a fifth), so blocks far past its near plane still cast shadows.
     */
    private static final float SWEEP = 1024.0F;
    /** The shadow length whose sideways shift is allowed for while the light turns between rebuilds. */
    private static final float TURN_REACH = 256.0F;
    /** Self-test negative control: no sweep, so sections outside the view never cast a shadow into it. */
    public static volatile boolean noSweepForTest;
    private static final float MAX_HALF_ANGLE = (float) Math.toRadians(80.0);

    private final Vector4f[] planes = new Vector4f[6];
    /** Planes along the light through the view's outline; the first {@link #edgeCount} are in use. */
    private final Vector4f[] edges = new Vector4f[9];
    private int edgeCount;
    private final Vector3f light = new Vector3f();
    private final Vector3f forward = new Vector3f();
    private final Vector3f builtForward = new Vector3f();
    private float halfWidth;
    private float halfHeight;
    private float builtHalfWidth;
    private float builtHalfHeight;
    private boolean active;
    private boolean builtActive;
    private boolean builtNoSweep;
    /** IP.4: nothing further than {@code max} on any axis; no view culling within {@code safe}. */
    private float max = Float.POSITIVE_INFINITY;
    private float safe;
    private float builtMax;
    private float builtSafe;

    ShadowViewCull() {
        for (int i = 0; i < planes.length; i++) {
            planes[i] = new Vector4f();
        }
        for (int i = 0; i < edges.length; i++) {
            edges[i] = new Vector4f();
        }
    }

    /**
     * Sets this frame's view. With a null, non-perspective or non-finite camera, nothing is culled.
     *
     * @param modelView        the camera's rotation (the world matrices are camera-relative)
     * @param projection       the camera's projection
     * @param shadowModelView  the shadow camera's model view: its view axis is the light's direction
     * @param turnDegrees      how much wider than the camera's the tested view's half angles are
     * @param slack            how far the camera may move before the commands are rebuilt
     * @param lightTurn        how much each part of the light's direction may change before they are
     */
    void set(@Nullable Matrix4f modelView, @Nullable Matrix4f projection, Matrix4f shadowModelView,
             float turnDegrees, float slack, float lightTurn) {
        active = modelView != null && projection != null && projection.m23() != 0.0F
                && modelView.isFinite() && projection.isFinite() && shadowModelView.isFinite();
        if (!active) {
            return;
        }
        Matrix4f wide = new Matrix4f(projection);
        halfWidth = halfAngle(wide.m00());
        halfHeight = halfAngle(wide.m11());
        if (turnDegrees > 0.0F) {
            wide.m00(widen(wide.m00(), turnDegrees));
            wide.m11(widen(wide.m11(), turnDegrees));
        }
        Matrix4f viewProjection = wide.mul(modelView);
        for (int i = 0; i < planes.length; i++) {
            Vector4f plane = viewProjection.frustumPlane(i, planes[i]);
            float length = (float) Math.sqrt(plane.x * plane.x + plane.y * plane.y + plane.z * plane.z);
            plane.div(length);
            plane.w += slack * 1.7320508F; // the camera may move up to slack on each axis
        }
        // The shadow camera looks along its -Z: light travels along -(third row of its rotation).
        light.set(-shadowModelView.m02(), -shadowModelView.m12(), -shadowModelView.m22()).normalize();
        findEdges(TURN_REACH * lightTurn * 1.7320508F);
        forward.set(-modelView.m02(), -modelView.m12(), -modelView.m22()).normalize();
    }

    /**
     * The planes along the light through the view's outline. A sum of two view planes with weights
     * above zero holds the whole view; weighted so that the light runs along it, it also holds everything
     * that can cast a shadow into the view. Pairs that share no edge give a plane that is merely
     * not needed, so they are not told apart.
     *
     * @param margin how far a shadow may shift sideways while the light turns before the next rebuild
     */
    private void findEdges(float margin) {
        edgeCount = 0;
        for (Vector4f in : planes) {
            float entering = in.x * light.x + in.y * light.y + in.z * light.z;
            if (entering <= 0.0F) {
                continue;
            }
            for (Vector4f out : planes) {
                float leaving = out.x * light.x + out.y * light.y + out.z * light.z;
                if (leaving >= 0.0F) {
                    continue;
                }
                Vector4f edge = edges[edgeCount];
                in.mul(-leaving, edge).add(out.x * entering, out.y * entering, out.z * entering, out.w * entering);
                float length = (float) Math.sqrt(edge.x * edge.x + edge.y * edge.y + edge.z * edge.z);
                if (length < 1.0E-4F) {
                    continue; // two parallel planes: no direction left
                }
                edge.div(length);
                edge.w += margin;
                edgeCount++;
            }
        }
    }

    /** A perspective projection's 1/tan(half angle) for a half angle {@code degrees} wider. */
    private static float widen(float focal, float degrees) {
        if (focal <= 0.0F) {
            return focal;
        }
        double half = Math.atan(1.0 / focal) + Math.toRadians(degrees);
        return (float) (1.0 / Math.tan(Math.min(half, MAX_HALF_ANGLE)));
    }

    /** Half the angle a projection sees, from its 1/tan(half angle). */
    private static float halfAngle(float focal) {
        return focal > 0.0F ? (float) Math.atan(1.0 / focal) : 0.0F;
    }

    /** Whether commands built for the last {@link #markBuilt} no longer cover this frame's view. */
    boolean stale() {
        if (noSweepForTest != builtNoSweep || max != builtMax || safe != builtSafe) {
            return true;
        }
        if (!active || !builtActive) {
            return active != builtActive;
        }
        // Turning and zooming out (letting go of a spyglass) use up the same margin.
        float zoom = Math.max(0.0F, Math.max(halfWidth - builtHalfWidth, halfHeight - builtHalfHeight));
        return Math.acos(Math.min(1.0F, forward.dot(builtForward))) + zoom > Math.toRadians(TURN_DEGREES);
    }

    void markBuilt() {
        builtNoSweep = noSweepForTest;
        builtMax = max;
        builtSafe = safe;
        builtActive = active;
        builtForward.set(forward);
        builtHalfWidth = halfWidth;
        builtHalfHeight = halfHeight;
    }

    /** The distance limits, widened by the reuse slack. */
    void setDistances(float max, float safe, float slack) {
        this.max = max + slack;
        this.safe = safe > 0.0F ? safe + slack : 0.0F;
    }

    /** Whether a box (camera-relative) reaches into the distance limit. */
    boolean withinDistance(float minX, float minY, float minZ, float maxX, float maxY, float maxZ) {
        return maxX >= -max && minX <= max && maxY >= -max && minY <= max && maxZ >= -max && minZ <= max;
    }

    /** Whether the shadow of a box (camera-relative) may fall inside the view. */
    boolean mayShadowView(float minX, float minY, float minZ, float maxX, float maxY, float maxZ) {
        if (!active || safe > 0.0F && maxX >= -safe && minX <= safe && maxY >= -safe && minY <= safe
                && maxZ >= -safe && minZ <= safe) {
            return true;
        }
        for (Vector4f p : planes) {
            float nearest = farthest(p, minX, minY, minZ, maxX, maxY, maxZ);
            float along = p.x * light.x + p.y * light.y + p.z * light.z;
            if (nearest + (noSweepForTest ? 0.0F : SWEEP) * Math.max(0.0F, along) < 0.0F) {
                return false;
            }
        }
        for (int i = 0; i < edgeCount; i++) {
            if (farthest(edges[i], minX, minY, minZ, maxX, maxY, maxZ) < 0.0F) {
                return false;
            }
        }
        return true;
    }

    /** How far the box reaches to a plane's inner side. */
    private static float farthest(Vector4f p, float minX, float minY, float minZ, float maxX, float maxY, float maxZ) {
        return (p.x > 0 ? maxX : minX) * p.x + (p.y > 0 ? maxY : minY) * p.y + (p.z > 0 ? maxZ : minZ) * p.z + p.w;
    }
}
