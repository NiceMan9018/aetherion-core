package com.NiceMan9018.AetherionCore.aetherion_core.mixin.accessor;

import net.minecraft.client.OptionInstance;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** Exposes the per-value tooltip supplier, which vanilla keeps private. */
@Mixin(OptionInstance.class)
public interface OptionInstanceAccessor {
    @Accessor("tooltip")
    OptionInstance.TooltipSupplier<?> aetherion$getTooltip();
}
