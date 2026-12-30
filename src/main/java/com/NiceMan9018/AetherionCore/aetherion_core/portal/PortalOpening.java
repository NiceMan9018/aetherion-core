package com.NiceMan9018.AetherionCore.aetherion_core.portal;

import com.NiceMan9018.AetherionCore.aetherion_core.api.viewport.PortalShape;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Vector4f;

/** Where on the screen a portal's opening is, to leave out everything behind it that does not show through it. */
public final class PortalOpening {
    /** Nearer to the camera's plane than this, a corner has no place on the screen: the edge is cut there. */
    private static final float NEAR = 0.02F;

    /** In normalised device coordinates, -1 to 1 across the screen. */
    public record Bounds(float minX, float minY, float maxX, float maxY) {
        static final Bounds ALL = new Bounds(-1.0F, -1.0F, 1.0F, 1.0F);
    }

    private PortalOpening() {
    }

    public static Bounds onScreen(PortalShape.Rect rect, Vec3 eye, Matrix4f viewRotation, Matrix4f projection) {
        Matrix4f toClip = new Matrix4f(projection).mul(viewRotation);
        Vec3 centre = rect.center().subtract(eye);
        Vec3 right = rect.right().scale(rect.width() * 0.5);
        Vec3 up = rect.up().scale(rect.height() * 0.5);
        Vector4f[] corners = {
                clip(toClip, centre.subtract(right).subtract(up)), clip(toClip, centre.add(right).subtract(up)),
                clip(toClip, centre.add(right).add(up)), clip(toClip, centre.subtract(right).add(up))};
        float minX = Float.MAX_VALUE, minY = Float.MAX_VALUE, maxX = -Float.MAX_VALUE, maxY = -Float.MAX_VALUE;
        for (int i = 0; i < 4; i++) {
            Vector4f a = corners[i];
            Vector4f b = corners[(i + 1) % 4];
            Vector4f[] points = {a, null};
            if (a.w < NEAR != b.w < NEAR) {
                points[1] = new Vector4f(a).lerp(b, (NEAR - a.w) / (b.w - a.w));
                points[1].w = NEAR;
            }
            for (Vector4f p : points) {
                if (p != null && p.w >= NEAR) {
                    minX = Math.min(minX, p.x / p.w);
                    maxX = Math.max(maxX, p.x / p.w);
                    minY = Math.min(minY, p.y / p.w);
                    maxY = Math.max(maxY, p.y / p.w);
                }
            }
        }
        minX = Math.max(-1.0F, minX);
        minY = Math.max(-1.0F, minY);
        maxX = Math.min(1.0F, maxX);
        maxY = Math.min(1.0F, maxY);
        return minX < maxX && minY < maxY ? new Bounds(minX, minY, maxX, maxY) : Bounds.ALL;
    }

    /** Corners of the ellipse between two of the rectangle's. */
    private static final int STEPS = 16;
    /** Around the rectangle, from its lower left corner on. */
    private static final int[][] CORNERS = {{-1, -1}, {1, -1}, {1, 1}, {-1, 1}};

    /**
     * What a portal's world shows in, relative to the eye, in fan order: the whole rectangle, or while it opens an ellipse with the
     * rectangle's proportions, cut off at its edges.
     *
     * @param open 0 to 1
     */
    public static float[] outline(PortalShape.Rect rect, Vec3 eye, float open) {
        Vec3 centre = rect.center().subtract(eye);
        Vec3 right = rect.right().scale(rect.width() * 0.5);
        Vec3 up = rect.up().scale(rect.height() * 0.5);
        int steps = open >= 1.0F ? 1 : STEPS;
        float[] outline = new float[4 * steps * 3];
        double size = edge(open);
        int at = 0;
        for (int corner = 0; corner < 4; corner++) {
            for (int step = 0; step < steps; step++) {
                double x = CORNERS[corner][0];
                double y = CORNERS[corner][1];
                if (steps > 1) {
                    double angle = Math.PI * (-0.75 + 0.5 * (corner + step / (double) steps));
                    double cos = Math.cos(angle);
                    double sin = Math.sin(angle);
                    double length = Math.min(size, 1.0 / Math.max(Math.abs(cos), Math.abs(sin)));
                    x = cos * length;
                    y = sin * length;
                }
                Vec3 point = centre.add(right.scale(x)).add(up.scale(y));
                outline[at++] = (float) point.x;
                outline[at++] = (float) point.y;
                outline[at++] = (float) point.z;
            }
        }
        return outline;
    }

    /** Where the ellipse's edge is, in half widths and half heights: at the corners once all is open. */
    public static float edge(float open) {
        return open * (float) Math.sqrt(2.0);
    }

    /** The projection of just this part of the screen, larger by {@code margin} on each side. */
    public static Matrix4f crop(Matrix4f projection, Bounds bounds, float margin) {
        float halfX = (bounds.maxX - bounds.minX) * 0.5F + margin;
        float halfY = (bounds.maxY - bounds.minY) * 0.5F + margin;
        float x = (bounds.minX + bounds.maxX) * 0.5F;
        float y = (bounds.minY + bounds.maxY) * 0.5F;
        return new Matrix4f().m00(1.0F / halfX).m11(1.0F / halfY).m30(-x / halfX).m31(-y / halfY).mul(projection);
    }

    private static Vector4f clip(Matrix4f toClip, Vec3 p) {
        return toClip.transform(new Vector4f((float) p.x, (float) p.y, (float) p.z, 1.0F));
    }
}
