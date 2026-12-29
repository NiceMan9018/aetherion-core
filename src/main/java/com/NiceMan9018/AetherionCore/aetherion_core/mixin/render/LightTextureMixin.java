package com.NiceMan9018.AetherionCore.aetherion_core.mixin.render;

import com.NiceMan9018.AetherionCore.aetherion_core.portal.LightmapOverride;
import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.client.renderer.LightTexture;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Points vanilla's lightmap sampler at a secondary world's lightmap while that world is drawn. */
@Mixin(LightTexture.class)
public abstract class LightTextureMixin {
    @Inject(method = "turnOnLightLayer", at = @At("HEAD"), cancellable = true)
    private void aetherion$secondaryLightmap(CallbackInfo ci) {
        int texture = LightmapOverride.texture;
        if (texture != 0) {
            RenderSystem.setShaderTexture(2, texture);
            ci.cancel();
        }
    }
}
