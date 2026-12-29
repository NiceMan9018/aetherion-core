package com.NiceMan9018.AetherionCore.aetherion_core.world;

import com.NiceMan9018.AetherionCore.aetherion_core.api.AetherionEngine;
import com.NiceMan9018.AetherionCore.aetherion_core.api.viewport.ViewportRegistry;
import com.NiceMan9018.AetherionCore.aetherion_core.chunk.compile.HiddenBlocks;
import com.NiceMan9018.AetherionCore.aetherion_core.mixin.accessor.BiomeManagerAccessor;
import com.NiceMan9018.AetherionCore.aetherion_core.portal.PortalRenderer;
import it.unimi.dsi.fastutil.longs.LongSet;
import net.minecraft.client.Minecraft;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;

/** The engine's side of the public API. The API itself names nothing from in here, so that it can be handed out alone. */
public final class ApiEngine implements AetherionEngine {
    @Override
    public ViewportRegistry viewports() {
        return WorldContextManager.get();
    }

    @Override
    public void hideBlocks(ResourceKey<Level> dimension, LongSet positions) {
        HiddenBlocks.set(dimension, positions);
    }

    @Override
    public boolean isLeftOut(AABB box) {
        return PortalRenderer.beforeOpening(box);
    }

    @Override
    public long biomeZoomSeed() {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.level == null) {
            throw new IllegalStateException("No world loaded");
        }
        return ((BiomeManagerAccessor) minecraft.level.getBiomeManager()).aetherion$getBiomeZoomSeed();
    }
}
