package com.NiceMan9018.AetherionCore.aetherion_core.mixin.accessor;

import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** 8.1: the settings screen wraps a tooltip's text to its description pane instead of vanilla's 170 px. */
@Mixin(Tooltip.class)
public interface TooltipAccessor {
    @Accessor("message")
    Component aetherion$getMessage();
}
