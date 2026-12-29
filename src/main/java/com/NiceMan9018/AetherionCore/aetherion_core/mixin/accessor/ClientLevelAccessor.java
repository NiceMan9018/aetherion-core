package com.NiceMan9018.AetherionCore.aetherion_core.mixin.accessor;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.LevelRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.gen.Accessor;

/** Lets a promoted secondary level report to the real level renderer instead of its detached one. */
@Mixin(ClientLevel.class)
public interface ClientLevelAccessor {
    @Mutable
    @Accessor("levelRenderer")
    void aetherion$setLevelRenderer(LevelRenderer renderer);

    @Accessor("mapData")
    java.util.Map<net.minecraft.world.level.saveddata.maps.MapId, net.minecraft.world.level.saveddata.maps.MapItemSavedData> aetherion$mapData();
}
