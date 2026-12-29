package com.NiceMan9018.AetherionCore.aetherion_core.mixin.render;

import com.NiceMan9018.AetherionCore.aetherion_core.portal.PortalSky;
import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.client.renderer.FogRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Vanilla keeps one fog colour, the player's world's; a portal's sky and clouds need their own world's. */
@Mixin(FogRenderer.class)
public abstract class FogRendererMixin {
    @Inject(method = "levelFogColor", at = @At("HEAD"), cancellable = true)
    private static void aetherion$portalFogColor(CallbackInfo ci) {
        float[] color = PortalSky.fogColor();
        if (color != null) {
            RenderSystem.setShaderFogColor(color[0], color[1], color[2]);
            ci.cancel();
        }
    }
}
