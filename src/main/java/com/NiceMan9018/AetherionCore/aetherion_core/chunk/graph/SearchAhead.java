package com.NiceMan9018.AetherionCore.aetherion_core.chunk.graph;

import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import net.minecraft.core.SectionPos;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;

import java.util.function.LongSupplier;

/**
 * The occlusion search for the section the camera is about to enter, done a little per frame before it gets there.
 * Without it the whole search falls into the frame of the crossing, which at a far render distance takes several
 * milliseconds. A wrong guess costs only the work: the renderer then searches at once, as it always can.
 */
public final class SearchAhead {
    /** How long before the crossing the search starts, in seconds. */
    private static final double LEAD = 0.3;
    /** A finished search older than this is done again; terrain may have changed since. */
    private static final long KEEP_NANOS = 500_000_000L;
    private static final int FRAMES = 10;
    private static final int MIN_CELLS = 2048;

    private final OcclusionGraph graph = new OcclusionGraph();
    private final RegionGroups groups;
    private ObjectArrayList<RenderSection> found = new ObjectArrayList<>(8192);
    private boolean active;
    /** The search is complete; what it found is being sorted by region. */
    private boolean searched;
    private boolean complete;
    private long since;
    private int x;
    private int y;
    private int z;
    private int radius;
    private boolean occlusion;

    private Vec3 last;
    private long lastTime;
    private double speedX;
    private double speedY;
    private double speedZ;

    public SearchAhead(RegionGroups groups) {
        this.groups = groups;
    }

    /** One frame's share, for a camera that stays in its section this frame. {@code lastCells}: size of a full search. {@code stamps} gives each search its stamp. */
    public void step(Vec3 camera, long now, int radius, int minSectionY, int sectionCount, boolean occlusion, int lastCells,
                     OcclusionGraph.SectionSource sections, CameraSpace.Blocks blocks, LongSupplier stamps) {
        follow(camera, now);
        double time = LEAD;
        int axis = -1;
        double[] at = {camera.x, camera.y, camera.z};
        double[] speed = {speedX, speedY, speedZ};
        for (int a = 0; a < 3; a++) {
            double inside = at[a] - Mth.floor(at[a] / 16.0) * 16.0;
            double left = speed[a] > 0.0 ? (16.0 - inside) / speed[a] : speed[a] < 0.0 ? inside / -speed[a] : Double.MAX_VALUE;
            if (left < time) {
                time = left;
                axis = a;
            }
        }
        if (axis < 0) {
            return; // what has been found stays for a camera that slows down at the border
        }
        int nx = SectionPos.posToSectionCoord(camera.x) + (axis == 0 ? speedX > 0.0 ? 1 : -1 : 0);
        int ny = SectionPos.posToSectionCoord(camera.y) + (axis == 1 ? speedY > 0.0 ? 1 : -1 : 0);
        int nz = SectionPos.posToSectionCoord(camera.z) + (axis == 2 ? speedZ > 0.0 ? 1 : -1 : 0);
        if (!isFor(nx, ny, nz, radius, occlusion) || complete && now - since > KEEP_NANOS) {
            x = nx;
            y = ny;
            z = nz;
            this.radius = radius;
            this.occlusion = occlusion;
            since = now;
            active = true;
            searched = false;
            complete = false;
            if (blocks == null) {
                graph.space.clear();
            } else {
                graph.space.fill(nx, ny, nz, Mth.floor(camera.x), Mth.floor(camera.y), Mth.floor(camera.z), blocks);
            }
            graph.begin(nx, ny, nz, radius, minSectionY, sectionCount, occlusion, sections, found);
        }
        if (!complete) {
            advance(Math.max(MIN_CELLS, lastCells / FRAMES), stamps);
        }
    }

    /**
     * The camera entered this section: what the search for it found, finished now if need be, or null if none was
     * made. Its {@link RegionGroups} are ready to apply. {@code spare} is kept for the next search in exchange.
     */
    public ObjectArrayList<RenderSection> take(Vec3 camera, long now, int x, int y, int z, int radius, boolean occlusion,
                                               ObjectArrayList<RenderSection> spare, LongSupplier stamps) {
        follow(camera, now);
        boolean usable = isFor(x, y, z, radius, occlusion) && now - since <= KEEP_NANOS
                && (!graph.space.valid() || graph.space.holds(Mth.floor(camera.x), Mth.floor(camera.y), Mth.floor(camera.z)));
        active = false;
        if (!usable) {
            return null;
        }
        while (!complete) {
            advance(Integer.MAX_VALUE, stamps);
        }
        ObjectArrayList<RenderSection> result = found;
        found = spare;
        return result;
    }

    private void advance(int count, LongSupplier stamps) {
        if (searched) {
            complete = groups.step(count);
        } else if (graph.step(count)) {
            searched = true;
            groups.begin(found, stamps.getAsLong());
        }
    }

    /** What was found may no longer hold: blocks around the camera changed. */
    public void forget() {
        active = false;
    }

    /** The camera's space the last search went out from. */
    public CameraSpace space() {
        return graph.space;
    }

    /** Places the last search looked at. */
    public int cells() {
        return graph.cells();
    }

    private boolean isFor(int x, int y, int z, int radius, boolean occlusion) {
        return active && this.x == x && this.y == y && this.z == z && this.radius == radius && this.occlusion == occlusion;
    }

    private void follow(Vec3 camera, long now) {
        double seconds = (now - lastTime) * 1.0E-9;
        if (last == null || seconds > 0.5 || last.distanceToSqr(camera) > 64.0) {
            speedX = speedY = speedZ = 0.0; // the first frame, a pause or a teleport
        } else if (seconds > 0.0) {
            double share = Math.min(1.0, seconds * 20.0);
            speedX += ((camera.x - last.x) / seconds - speedX) * share;
            speedY += ((camera.y - last.y) / seconds - speedY) * share;
            speedZ += ((camera.z - last.z) / seconds - speedZ) * share;
        }
        last = camera;
        lastTime = now;
    }
}
