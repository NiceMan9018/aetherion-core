package com.NiceMan9018.AetherionCore.aetherion_core.sight;

/**
 * Whether anything of a box can be seen from a point: lines to a net of points on the sides that face it. A gap of one
 * block shows at least one block of what is behind it, and the points are closer together than that. The box is taken
 * larger than the thing in it, as legs and heads reach out and things move until the next answer.
 */
public final class SightLines {
    public static final int HIDDEN = -1;
    /** Larger things are always drawn. */
    public static final double MAX_SIZE = 8.0;
    public static final double MARGIN = 0.5;
    private static final double SPACING = 0.75;

    private SightLines() {
    }

    /**
     * @param hint the point that was seen last time, tried first
     * @return a point that can be seen, or {@link #HIDDEN}. Anything unknown on the way counts as see-through.
     */
    public static int test(SightGrid grid, double eyeX, double eyeY, double eyeZ,
                           double minX, double minY, double minZ, double maxX, double maxY, double maxZ, int hint) {
        minX -= MARGIN;
        minY -= MARGIN;
        minZ -= MARGIN;
        maxX += MARGIN;
        maxY += MARGIN;
        maxZ += MARGIN;
        double sizeX = maxX - minX, sizeY = maxY - minY, sizeZ = maxZ - minZ;
        double most = MAX_SIZE + 2.0 * MARGIN;
        if (!(sizeX <= most && sizeY <= most && sizeZ <= most) // also when it is not a number
                || eyeX >= minX && eyeX <= maxX && eyeY >= minY && eyeY <= maxY && eyeZ >= minZ && eyeZ <= maxZ) {
            return 0;
        }
        int nx = (int) Math.ceil(sizeX / SPACING), ny = (int) Math.ceil(sizeY / SPACING), nz = (int) Math.ceil(sizeZ / SPACING);
        // The sides towards the eye; none on an axis where the eye is between both.
        int sideX = eyeX < minX ? 0 : eyeX > maxX ? nx : -1;
        int sideY = eyeY < minY ? 0 : eyeY > maxY ? ny : -1;
        int sideZ = eyeZ < minZ ? 0 : eyeZ > maxZ ? nz : -1;
        int points = (nx + 1) * (ny + 1) * (nz + 1);
        boolean asked = false;
        for (int n = hint >= 0 && hint < points ? -1 : 0; n < points; n++) {
            int point = n < 0 ? hint : n;
            int ix = point % (nx + 1), iy = point / (nx + 1) % (ny + 1), iz = point / (nx + 1) / (ny + 1);
            if (ix != sideX && iy != sideY && iz != sideZ) {
                continue;
            }
            double x = minX + sizeX * ix / nx, y = minY + sizeY * iy / ny, z = minZ + sizeZ * iz / nz;
            if (grid.opaqueAt(floor(x), floor(y), floor(z))) {
                continue; // inside a wall: nothing of it shows there
            }
            asked = true;
            if (open(grid, eyeX, eyeY, eyeZ, x, y, z)) {
                return point;
            }
        }
        return asked ? HIDDEN : 0;
    }

    /** Whether no known opaque block is between the two points; the blocks they are in do not count. */
    static boolean open(SightGrid grid, double fromX, double fromY, double fromZ, double toX, double toY, double toZ) {
        int x = floor(fromX), y = floor(fromY), z = floor(fromZ);
        int endX = floor(toX), endY = floor(toY), endZ = floor(toZ);
        double dx = toX - fromX, dy = toY - fromY, dz = toZ - fromZ;
        int stepX = dx > 0.0 ? 1 : -1, stepY = dy > 0.0 ? 1 : -1, stepZ = dz > 0.0 ? 1 : -1;
        double perX = Math.abs(1.0 / dx), perY = Math.abs(1.0 / dy), perZ = Math.abs(1.0 / dz);
        double nextX = x == endX ? Double.POSITIVE_INFINITY : (dx > 0.0 ? x + 1 - fromX : fromX - x) * perX;
        double nextY = y == endY ? Double.POSITIVE_INFINITY : (dy > 0.0 ? y + 1 - fromY : fromY - y) * perY;
        double nextZ = z == endZ ? Double.POSITIVE_INFINITY : (dz > 0.0 ? z + 1 - fromZ : fromZ - z) * perZ;
        int cellX = Integer.MIN_VALUE, cellY = 0, cellZ = 0;
        SightGrid.Cell cell = null;
        for (int left = Math.abs(endX - x) + Math.abs(endY - y) + Math.abs(endZ - z); left > 1; left--) {
            // An axis that has arrived is done, whatever rounding says.
            if (nextX <= nextY && nextX <= nextZ) {
                x += stepX;
                nextX = x == endX ? Double.POSITIVE_INFINITY : nextX + perX;
            } else if (nextY <= nextZ) {
                y += stepY;
                nextY = y == endY ? Double.POSITIVE_INFINITY : nextY + perY;
            } else {
                z += stepZ;
                nextZ = z == endZ ? Double.POSITIVE_INFINITY : nextZ + perZ;
            }
            int sx = x >> 4, sy = y >> 4, sz = z >> 4;
            if (sx != cellX || sy != cellY || sz != cellZ) {
                cellX = sx;
                cellY = sy;
                cellZ = sz;
                cell = grid.get(sx, sy, sz);
                if (cell == null && grid.inWorld(sy)) {
                    return true;
                }
            }
            if (cell != null && cell.opaqueAt(x, y, z)) {
                return false;
            }
        }
        return true;
    }

    private static int floor(double value) {
        return (int) Math.floor(value);
    }
}
