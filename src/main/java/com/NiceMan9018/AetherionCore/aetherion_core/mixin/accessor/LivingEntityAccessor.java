package com.NiceMan9018.AetherionCore.aetherion_core.mixin.accessor;

import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** The attack cooldown, which also raises the hand: carried over when walking through a portal. */
@Mixin(LivingEntity.class)
public interface LivingEntityAccessor {
    @Accessor("attackStrengthTicker")
    int aetherion$getAttackStrengthTicker();

    @Accessor("attackStrengthTicker")
    void aetherion$setAttackStrengthTicker(int ticks);
}
