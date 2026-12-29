package com.NiceMan9018.AetherionCore.aetherion_core.mixin.render;

import com.NiceMan9018.AetherionCore.aetherion_core.shader.pipeline.FramebufferBinding;
import net.minecraft.client.renderer.ShaderInstance;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Phase 7.2: a vanilla (or mod) shader draws into the main framebuffer, so it is bound back first. */
@Mixin(ShaderInstance.class)
public abstract class ShaderApplyMixin {
    @Inject(method = "apply", at = @At("HEAD"))
    private void aetherion$restoreMain(CallbackInfo ci) {
        FramebufferBinding.beforeShaderApply(this);
    }
}
