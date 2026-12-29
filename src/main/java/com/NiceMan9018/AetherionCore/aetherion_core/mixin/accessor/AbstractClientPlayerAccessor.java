package com.NiceMan9018.AetherionCore.aetherion_core.mixin.accessor;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.AbstractClientPlayer;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.gen.Accessor;

/** For the player, who goes from one world to another without being replaced. */
@Mixin(AbstractClientPlayer.class)
public interface AbstractClientPlayerAccessor {
    @Mutable
    @Final
    @Accessor("clientLevel")
    void aetherion$setClientLevel(ClientLevel level);
}
