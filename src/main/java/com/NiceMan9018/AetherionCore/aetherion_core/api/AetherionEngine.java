package com.NiceMan9018.AetherionCore.aetherion_core.api;

import com.NiceMan9018.AetherionCore.aetherion_core.api.viewport.ViewportRegistry;
import it.unimi.dsi.fastutil.longs.LongSet;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;

/** What stands behind {@link AetherionApi}. Only Aetherion Core implements this; other mods use {@link AetherionApi}. */
public interface AetherionEngine {
    ViewportRegistry viewports();

    void hideBlocks(ResourceKey<Level> dimension, LongSet positions);

    boolean isLeftOut(AABB box);

    long biomeZoomSeed();
}
