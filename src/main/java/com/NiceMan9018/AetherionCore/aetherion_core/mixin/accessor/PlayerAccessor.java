package com.NiceMan9018.AetherionCore.aetherion_core.mixin.accessor;

import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** The item held a tick ago: any other one starts the attack cooldown, which lowers the hand. Carried over when walking through a portal. */
@Mixin(Player.class)
public interface PlayerAccessor {
    @Accessor("lastItemInMainHand")
    ItemStack aetherion$getLastItemInMainHand();

    @Accessor("lastItemInMainHand")
    void aetherion$setLastItemInMainHand(ItemStack stack);
}
