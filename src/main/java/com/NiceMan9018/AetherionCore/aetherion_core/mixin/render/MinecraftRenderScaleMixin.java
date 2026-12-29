package com.NiceMan9018.AetherionCore.aetherion_core.mixin.render;

import com.NiceMan9018.AetherionCore.aetherion_core.shader.pipeline.RenderScale;
import com.mojang.blaze3d.pipeline.RenderTarget;
import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Phase 8.2: during the level pass at a reduced render scale, the main framebuffer is the scaled one.
 * While a world behind a portal is drawn with its own shader pipeline, it is that picture's target.
 * Phase 8.3: while a portal's world draws at a reduced Portal Render Scale, it is the portal's target.
 */
@Mixin(Minecraft.class)
public abstract class MinecraftRenderScaleMixin {
    @Inject(method = "getMainRenderTarget", at = @At("HEAD"), cancellable = true)
    private void aetherion$scaledTarget(CallbackInfoReturnable<RenderTarget> cir) {
        RenderTarget scaled = com.NiceMan9018.AetherionCore.aetherion_core.portal.PortalPictures.current();
        if (scaled == null) {
            scaled = com.NiceMan9018.AetherionCore.aetherion_core.portal.PortalScale.current();
        }
        if (scaled == null) {
            scaled = RenderScale.current();
        }
        if (scaled != null) {
            cir.setReturnValue(scaled);
        }
    }
}
