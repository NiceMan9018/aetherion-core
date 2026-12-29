package com.NiceMan9018.AetherionCore.aetherion_core.api.viewport;

/**
 * Opens viewports into secondary dimensions. While no viewport is open the secondary-world
 * system is dormant: no extra level, memory or per-frame work exists.
 *
 * <p>All methods must be called on the render (client main) thread.
 */
public interface ViewportRegistry {

    /**
     * Opens a viewport. The first viewport with a feed creates a secondary level and attaches
     * {@code feed} to it; later viewports with the same feed instance share that level, whose
     * chunks are kept around one of them only. Portals that lead to places far apart need a feed
     * each, also within one dimension.
     *
     * @throws IllegalStateException if no world is loaded, or the feed already serves another dimension
     */
    ViewportHandle register(ViewportDescriptor descriptor, SecondaryLevelFeed feed);

    /** True when no viewport is open. */
    boolean isDormant();
}
