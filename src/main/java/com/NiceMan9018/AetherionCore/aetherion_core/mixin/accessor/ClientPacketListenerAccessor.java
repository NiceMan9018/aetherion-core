package com.NiceMan9018.AetherionCore.aetherion_core.mixin.accessor;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.multiplayer.ClientPacketListener;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(ClientPacketListener.class)
public interface ClientPacketListenerAccessor {
    @Accessor("level")
    void aetherion$setLevel(ClientLevel level);

    @Accessor("levelData")
    void aetherion$setLevelData(ClientLevel.ClientLevelData data);

    @Accessor("serverChunkRadius")
    int aetherion$serverChunkRadius();

    @Accessor("serverSimulationDistance")
    int aetherion$serverSimulationDistance();
}
