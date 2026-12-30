package com.NiceMan9018.AetherionCore.aetherion_core.chunk.graph;

import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import net.minecraft.server.level.ChunkTrackingView;

/**
 * Breadth-first search outward from the camera's section that finds every section a sightline could
 * reach. Each section stores which pairs of its faces are connected through non-opaque blocks
 * ({@link RenderSection#visibility}, 36 bits); the search only leaves a section through a face that is
 * connected to a face it entered by. Walls of solid terrain therefore stop the search, which is what
 * hides caves under a mountain, or the surface when you're in a cave.
 *
 * <p>Steps only move away from the camera on each axis, so every section is reached at its shortest
 * step count, its incoming faces are complete before it is expanded, and the search can't loop.
 * All working arrays are reused between runs; a run allocates nothing once they are sized.
 */
public final class OcclusionGraph {
    public interface SectionSource {
        /** The section at these coordinates, created if its chunk is loaded; null otherwise. */
        RenderSection get(int x, int y, int z);
    }

    private static final int ALL_FACES = 0x3F;
    private static final int DOWN = 0, UP = 1, NORTH = 2, SOUTH = 3, WEST = 4, EAST = 5;

    private int radius = -1;
    private int height;
    private int diameter;
    private int[] stamp = new int[0];
    private byte[] incoming = new byte[0];
    private int[] queue = new int[0];
    /** The section of each queued cell. */
    private RenderSection[] found = new RenderSection[0];
    private SectionSource sections;
    /** What the camera can reach around it; set by the caller before {@link #begin}, cleared where it does not apply. */
    public final CameraSpace space = new CameraSpace();
    private int currentStamp;

    // The search under way: queue cells from head to tail are still to be looked at.
    private int head;
    private int tail;
    private int cameraX;
    private int cameraY;
    private int cameraZ;
    private int minSectionY;
    private boolean useOcclusion;
    private ObjectArrayList<RenderSection> out;

    /**
     * Starts a search that fills {@code out} with the reachable sections, nearest first; {@link #step} does the
     * work. A search still under way is given up.
     *
     * @param useOcclusion false to treat every section as transparent (only render distance applies)
     */
    public void begin(int cameraX, int cameraY, int cameraZ, int radius, int minSectionY, int sectionCount,
                       boolean useOcclusion, SectionSource sections, ObjectArrayList<RenderSection> out) {
        out.clear();
        java.util.Arrays.fill(found, head, tail, null); // of a search given up
        resize(radius, sectionCount);
        this.sections = sections;
        this.cameraX = cameraX;
        this.cameraY = cameraY;
        this.cameraZ = cameraZ;
        this.minSectionY = minSectionY;
        this.useOcclusion = useOcclusion;
        this.out = out;
        if (++currentStamp == Integer.MAX_VALUE) {
            java.util.Arrays.fill(stamp, 0);
            currentStamp = 1;
        }
        int maxSectionY = minSectionY + sectionCount - 1;
        int startY = Math.max(minSectionY, Math.min(maxSectionY, cameraY));
        head = 0;
        tail = 0;

        if (cameraY == startY) {
            int cell = index(0, 0, startY - minSectionY);
            found[tail] = sections.get(cameraX, startY, cameraZ);
            stamp[cell] = currentStamp;
            incoming[cell] = (byte) ALL_FACES;
            queue[tail++] = cell;
        } else {
            // Camera above or below the world: seed the nearest layer, entered from the camera's side.
            int face = cameraY > maxSectionY ? UP : DOWN;
            for (int dx = -radius; dx <= radius; dx++) {
                for (int dz = -radius; dz <= radius; dz++) {
                    if (ChunkTrackingView.isInViewDistance(cameraX, cameraZ, radius, cameraX + dx, cameraZ + dz)) {
                        int cell = index(dx, dz, startY - minSectionY);
                        found[tail] = sections.get(cameraX + dx, startY, cameraZ + dz);
                        stamp[cell] = currentStamp;
                        incoming[cell] = (byte) (1 << face);
                        queue[tail++] = cell;
                    }
                }
            }
        }
    }

    /** Looks at up to {@code cells} more places. Returns true when the search is complete. */
    public boolean step(int cells) {
        int maxSectionY = minSectionY + height - 1;
        int startY = Math.max(minSectionY, Math.min(maxSectionY, cameraY));
        int head = this.head;
        int tail = this.tail;
        int end = (int) Math.min(Integer.MAX_VALUE, (long) head + cells);
        while (head < tail && head < end) {
            RenderSection section = found[head];
            found[head] = null; // keeps nothing alive between runs
            int cell = queue[head++];
            int ly = cell % height;
            int column = cell / height;
            int dz = column % diameter - radius;
            int dx = column / diameter - radius;
            int x = cameraX + dx;
            int y = minSectionY + ly;
            int z = cameraZ + dz;

            if (section != null) {
                out.add(section);
            }
            int exits;
            // The camera's section and the 26 around it are always see-through: the camera can sit at
            // a section's edge or corner, where sightlines into a neighbour need not cross the faces the
            // coarse face-to-face test models, and a foreground section must never drop out (2026-12-17).
            boolean nearCamera = cameraY == startY && Math.abs(dx) <= 1 && Math.abs(dz) <= 1 && Math.abs(y - startY) <= 1;
            if (nearCamera && useOcclusion && space.valid()) {
                // On to another of these always; out of them only where the camera's own space goes.
                int out = space.exits(dx, y - startY, dz);
                exits = (dx == 1 ? 0 : 1 << EAST) | (dx == -1 ? 0 : 1 << WEST) | (dz == 1 ? 0 : 1 << SOUTH) | (dz == -1 ? 0 : 1 << NORTH)
                        | (y - startY == 1 ? 0 : 1 << UP) | (y - startY == -1 ? 0 : 1 << DOWN) | out;
            } else if (nearCamera || !useOcclusion || section == null || !section.built) {
                exits = ALL_FACES;
            } else {
                exits = exitFaces(section.visibility, incoming[cell] & ALL_FACES);
            }

            // Move only away from the camera on each axis.
            if ((exits & 1 << DOWN) != 0 && y <= startY && y > minSectionY) {
                tail = visit(dx, dz, ly - 1, UP, tail, section, x, y - 1, z);
            }
            if ((exits & 1 << UP) != 0 && y >= startY && y < maxSectionY) {
                tail = visit(dx, dz, ly + 1, DOWN, tail, section, x, y + 1, z);
            }
            if ((exits & 1 << NORTH) != 0 && dz <= 0 && inRange(cameraX, cameraZ, x, z - 1)) {
                tail = visit(dx, dz - 1, ly, SOUTH, tail, section, x, y, z - 1);
            }
            if ((exits & 1 << SOUTH) != 0 && dz >= 0 && inRange(cameraX, cameraZ, x, z + 1)) {
                tail = visit(dx, dz + 1, ly, NORTH, tail, section, x, y, z + 1);
            }
            if ((exits & 1 << WEST) != 0 && dx <= 0 && inRange(cameraX, cameraZ, x - 1, z)) {
                tail = visit(dx - 1, dz, ly, EAST, tail, section, x - 1, y, z);
            }
            if ((exits & 1 << EAST) != 0 && dx >= 0 && inRange(cameraX, cameraZ, x + 1, z)) {
                tail = visit(dx + 1, dz, ly, WEST, tail, section, x + 1, y, z);
            }
        }
        this.head = head;
        this.tail = tail;
        return head == tail;
    }

    /** Places the search has looked at so far. */
    public int cells() {
        return head;
    }

    private boolean inRange(int cameraX, int cameraZ, int x, int z) {
        return ChunkTrackingView.isInViewDistance(cameraX, cameraZ, radius, x, z);
    }

    /** Queues a neighbour, or adds the face it is entered by if it is already queued. */
    private int visit(int dx, int dz, int ly, int enteredFace, int tail, RenderSection from, int x, int y, int z) {
        int cell = index(dx, dz, ly);
        if (stamp[cell] != currentStamp) {
            stamp[cell] = currentStamp;
            incoming[cell] = (byte) (1 << enteredFace);
            int left = enteredFace ^ 1; // faces are numbered in opposite pairs
            RenderSection section = from == null ? null : from.beside[left];
            if (section == null) {
                section = sections.get(x, y, z);
                if (section != null && from != null) {
                    from.beside[left] = section;
                    section.beside[enteredFace] = from;
                }
            }
            found[tail] = section;
            queue[tail++] = cell;
        } else {
            incoming[cell] |= (byte) (1 << enteredFace);
        }
        return tail;
    }

    private static int exitFaces(long visibility, int entered) {
        int exits = 0;
        for (int face = 0; face < 6; face++) {
            if ((entered & 1 << face) != 0) {
                exits |= (int) (visibility >>> (face * 6)) & ALL_FACES;
            }
        }
        return exits;
    }

    private int index(int dx, int dz, int ly) {
        return ((dx + radius) * diameter + (dz + radius)) * height + ly;
    }

    private void resize(int radius, int sectionCount) {
        if (radius == this.radius && sectionCount == this.height) {
            return;
        }
        this.radius = radius;
        this.height = sectionCount;
        this.diameter = radius * 2 + 1;
        int cells = diameter * diameter * sectionCount;
        stamp = new int[cells];
        incoming = new byte[cells];
        queue = new int[cells];
        found = new RenderSection[cells];
        currentStamp = 0;
        head = tail = 0;
    }
}
