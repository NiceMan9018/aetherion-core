package com.NiceMan9018.AetherionCore.aetherion_core.mixin.render;

import com.NiceMan9018.AetherionCore.aetherion_core.shader.PackDrawSettings;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.ScreenEffectRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** IP.3: no underwater overlay under a shader pack unless it asks for one. */
@Mixin(ScreenEffectRenderer.class)
public abstract class ScreenEffectRendererMixin {
    @Inject(method = "renderWater", at = @At("HEAD"), cancellable = true)
    private static void aetherion$underwater(Minecraft minecraft, PoseStack poseStack, CallbackInfo ci) {
        if (!PackDrawSettings.underwaterOverlay()) {
            ci.cancel();
        }
    }
}
