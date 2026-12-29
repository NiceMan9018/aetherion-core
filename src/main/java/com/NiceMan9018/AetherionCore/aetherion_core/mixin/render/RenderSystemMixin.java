package com.NiceMan9018.AetherionCore.aetherion_core.mixin.render;

import com.NiceMan9018.AetherionCore.aetherion_core.nativepack.NativePacks;
import com.NiceMan9018.AetherionCore.aetherion_core.shader.pipeline.PackPipelines;
import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.client.renderer.ShaderInstance;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Shader pack geometry (Phase 4b.5): while the world is drawn with a pack, the shader vanilla set
 * for a draw is swapped for the pack program that draws that geometry. Every vanilla draw path
 * reads its shader here; the stored shader is untouched, so vanilla's state stays as it expects.
 */
@Mixin(RenderSystem.class)
public abstract class RenderSystemMixin {
    @Inject(method = "getShader", at = @At("RETURN"), cancellable = true)
    private static void aetherion$packShader(CallbackInfoReturnable<ShaderInstance> cir) {
        ShaderInstance shader = cir.getReturnValue();
        if (shader != null && PackPipelines.routing) {
            ShaderInstance routed = PackPipelines.routedShader(shader);
            if (routed != null) {
                cir.setReturnValue(routed);
            }
        } else if (shader != null && NativePacks.routing) {
            ShaderInstance routed = NativePacks.shaderFor(shader);
            if (routed != null) {
                cir.setReturnValue(routed);
            }
        }
    }

    /** Phase 7.4b: the frame's last draw is queued; fence what it streamed before the swap. */
    @Inject(method = "flipFrame", at = @At("HEAD"))
    private static void aetherion$endFrame(long window, org.spongepowered.asm.mixin.injection.callback.CallbackInfo ci) {
        com.NiceMan9018.AetherionCore.aetherion_core.gpu.buffer.ImmediateUploads.endFrame();
        com.NiceMan9018.AetherionCore.aetherion_core.gpu.buffer.SpareBuffers.endFrame();
    }
}
