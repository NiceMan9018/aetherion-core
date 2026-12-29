package com.NiceMan9018.AetherionCore.aetherion_core.chunk;

import net.minecraft.core.Direction;

/**
 * Quads are bucketed by the axis they face: group 0 holds quads that are not axis-aligned, groups 1..6
 * hold quads whose front side faces {@link Direction} {@code group - 1}. A whole group can be skipped
 * when the camera is behind every plane it could contain (back-face culling per group, on the CPU).
 */
public final class FaceGroups {
    public static final int UNASSIGNED = 0;
    public static final int COUNT = 7;
    public static final int ALL = (1 << COUNT) - 1;

    /**
     * Vanilla model elements may extend at most one block beyond their block ([-16, 32] pixels), so a
     * face can sit up to one block outside its section. The visibility test allows for that.
     */
    private static final double OVERHANG = 1.0;

    private FaceGroups() {
    }

    public static int of(Direction direction) {
        return 1 + direction.ordinal();
    }

    /** Along one axis: as long as this stays the same, so does what {@link #visibleMask} says about every section. */
    public static long maskKey(double camera) {
        return (long) Math.ceil((camera + OVERHANG) / 16.0) << 32 | (long) Math.floor((camera - OVERHANG) / 16.0) & 0xFFFFFFFFL;
    }

    /** Groups that can contain faces turned towards a camera at (x, y, z), for the section at origin (ox, oy, oz). */
    public static int visibleMask(double x, double y, double z, int ox, int oy, int oz) {
        int mask = 1 << UNASSIGNED;
        if (y < oy + 16 + OVERHANG) mask |= 1 << of(Direction.DOWN);
        if (y > oy - OVERHANG) mask |= 1 << of(Direction.UP);
        if (z < oz + 16 + OVERHANG) mask |= 1 << of(Direction.NORTH);
        if (z > oz - OVERHANG) mask |= 1 << of(Direction.SOUTH);
        if (x < ox + 16 + OVERHANG) mask |= 1 << of(Direction.WEST);
        if (x > ox - OVERHANG) mask |= 1 << of(Direction.EAST);
        return mask;
    }
}
