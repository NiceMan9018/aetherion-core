package com.NiceMan9018.AetherionCore.aetherion_core.mixin.render;

import com.NiceMan9018.AetherionCore.aetherion_core.shader.pipeline.PrelinkedProgram;
import com.mojang.blaze3d.shaders.ProgramManager;
import com.mojang.blaze3d.shaders.Shader;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Pack programs that were compiled ahead become a {@code ShaderInstance} without compiling again. */
@Mixin(ProgramManager.class)
public abstract class ProgramManagerMixin {
    @Inject(method = "createProgram", at = @At("HEAD"), cancellable = true)
    private static void aetherion$prelinked(CallbackInfoReturnable<Integer> cir) {
        if (PrelinkedProgram.pending != 0) {
            cir.setReturnValue(PrelinkedProgram.pending);
        }
    }

    @Inject(method = "linkShader", at = @At("HEAD"), cancellable = true)
    private static void aetherion$linkedAlready(Shader shader, CallbackInfo ci) {
        if (PrelinkedProgram.pending != 0) {
            PrelinkedProgram.pending = 0;
            ci.cancel();
        }
    }
}
