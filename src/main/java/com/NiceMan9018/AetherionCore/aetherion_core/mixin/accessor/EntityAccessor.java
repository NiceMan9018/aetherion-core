package com.NiceMan9018.AetherionCore.aetherion_core.mixin.accessor;

import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

/** For the player, who goes from one world to another without being replaced. */
@Mixin(Entity.class)
public interface EntityAccessor {
    @Invoker("setLevel")
    void aetherion$setLevel(Level level);
}
