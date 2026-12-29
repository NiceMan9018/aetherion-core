package com.NiceMan9018.AetherionCore.aetherion_core.chunk.graph;

import it.unimi.dsi.fastutil.objects.ObjectArrayList;

/**
 * Sorts what an occlusion search found by region, a part per frame. Until {@link #apply} the regions keep showing the
 * search before. Two can be under way at once, each with its own lists in the regions ({@code slot}).
 *
 * <p>Sections get the new search's stamp while the old one still counts, so "reached" means a stamp at least as high
 * as the current one: for a few frames that also holds for what only the next search reaches, never for less.
 */
public final class RegionGroups {
    public static final int SLOTS = 2;

    private final int slot;
    private final ObjectArrayList<RenderRegion> regions = new ObjectArrayList<>();
    private ObjectArrayList<RenderSection> sections;
    private int next;
    private long stamp;

    public RegionGroups(int slot) {
        this.slot = slot;
    }

    /** @param stamp higher than that of any search before, finished or not */
    public void begin(ObjectArrayList<RenderSection> sections, long stamp) {
        this.sections = sections;
        this.stamp = stamp;
        next = 0;
        regions.clear();
    }

    /** Sorts up to {@code count} more sections. Returns true when all are done. */
    public boolean step(int count) {
        int end = (int) Math.min(sections.size(), (long) next + count);
        for (int i = next; i < end; i++) {
            RenderSection section = sections.get(i);
            if (section.searchStamp < stamp) {
                section.searchStamp = stamp; // the other search may have a later one
            }
            RenderRegion region = section.region;
            if (region.comingStamp[slot] != stamp) {
                region.comingStamp[slot] = stamp;
                region.coming[slot].clear();
                regions.add(region); // in first-reached order
            }
            region.coming[slot].add(section);
        }
        next = end;
        return next == sections.size();
    }

    /** All sorted: the regions change over to it. Fills {@code out} with them and returns the stamp. */
    public long apply(ObjectArrayList<RenderRegion> out) {
        out.clear();
        out.addAll(regions);
        for (int i = 0, n = regions.size(); i < n; i++) {
            RenderRegion region = regions.get(i);
            ObjectArrayList<RenderSection> before = region.reachable;
            region.reachable = region.coming[slot];
            region.coming[slot] = before;
            region.relevantStale = true;
        }
        regions.clear();
        sections = null;
        return stamp;
    }
}
