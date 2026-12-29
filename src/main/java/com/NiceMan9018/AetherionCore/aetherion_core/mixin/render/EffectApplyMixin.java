package com.NiceMan9018.AetherionCore.aetherion_core.mixin.render;

import com.NiceMan9018.AetherionCore.aetherion_core.shader.pipeline.FramebufferBinding;
import net.minecraft.client.renderer.EffectInstance;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Phase 7.2: post effects (entity outlines, the transparency chain) start from the main framebuffer. */
@Mixin(EffectInstance.class)
public abstract class EffectApplyMixin {
    @Inject(method = "apply", at = @At("HEAD"))
    private void aetherion$restoreMain(CallbackInfo ci) {
        FramebufferBinding.restoreMain();
    }
}
