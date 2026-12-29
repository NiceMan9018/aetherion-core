package com.NiceMan9018.AetherionCore.aetherion_core.shader.geometry;

/** {@code at_tangent} of a quad: terrain's vertices and vanilla's quads drawn with a pack program. */
public final class QuadTangent {
    private QuadTangent() {
    }

    /**
     * Tangent along increasing u in the quad's plane, at right angles to the unit normal n; w is +1 when
     * (t × n) points along increasing v, else -1: packs build the binormal as cross(t, n) * w (B20).
     * A quad with degenerate UVs gets any perpendicular.
     *
     * @param e1x the first edge (vertex 0 to 1), with its change in u and v; e2 is vertex 0 to 2
     * @param out x, y, z, w
     */
    public static void compute(float nx, float ny, float nz,
                               float e1x, float e1y, float e1z, float du1, float dv1,
                               float e2x, float e2y, float e2z, float du2, float dv2, float[] out) {
        float det = du1 * dv2 - du2 * dv1;
        float tx, ty, tz, bx, by, bz;
        if (Math.abs(det) > 1.0E-12F) {
            float r = 1.0F / det;
            tx = (e1x * dv2 - e2x * dv1) * r;
            ty = (e1y * dv2 - e2y * dv1) * r;
            tz = (e1z * dv2 - e2z * dv1) * r;
            bx = (e2x * du1 - e1x * du2) * r;
            by = (e2y * du1 - e1y * du2) * r;
            bz = (e2z * du1 - e1z * du2) * r;
        } else {
            tx = 1.0F;
            ty = 0.0F;
            tz = 0.0F;
            bx = 0.0F;
            by = 0.0F;
            bz = 0.0F;
        }
        // Gram-Schmidt against the normal.
        float d = tx * nx + ty * ny + tz * nz;
        tx -= nx * d;
        ty -= ny * d;
        tz -= nz * d;
        float length = (float) Math.sqrt(tx * tx + ty * ty + tz * tz);
        if (length < 1.0E-8F) {
            // u runs along the normal (or no UVs): any perpendicular will do.
            boolean yMajor = Math.abs(ny) > 0.9F;
            tx = yMajor ? 1.0F : -nz;
            ty = 0.0F;
            tz = yMajor ? 0.0F : nx;
            length = (float) Math.sqrt(tx * tx + tz * tz);
        }
        out[0] = tx / length;
        out[1] = ty / length;
        out[2] = tz / length;
        float cx = out[1] * nz - out[2] * ny;
        float cy = out[2] * nx - out[0] * nz;
        float cz = out[0] * ny - out[1] * nx;
        out[3] = cx * bx + cy * by + cz * bz < 0.0F ? -1.0F : 1.0F;
    }
}
