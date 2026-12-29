package com.NiceMan9018.AetherionCore.aetherion_core.mixin.accessor;

import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import net.minecraft.client.renderer.chunk.RenderRegionCache;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(RenderRegionCache.class)
public interface RenderRegionCacheAccessor {
    /** Block copies per chunk column, by {@code ChunkPos.asLong}. */
    @Accessor("chunkInfoCache")
    Long2ObjectMap<?> aetherion$columns();
}
