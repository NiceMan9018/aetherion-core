package com.NiceMan9018.AetherionCore.aetherion_core.mixin.render;

import com.NiceMan9018.AetherionCore.aetherion_core.gpu.buffer.ImmediateUploads;
import com.mojang.blaze3d.vertex.VertexBuffer;
import com.mojang.blaze3d.vertex.VertexFormat;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Phase 7.4b: marks each format's immediate-draw buffer, the one {@link ImmediateUploads} streams into. */
@Mixin(VertexFormat.class)
public abstract class VertexFormatMixin {
    @Inject(method = "getImmediateDrawVertexBuffer", at = @At("RETURN"))
    private void aetherion$markImmediate(CallbackInfoReturnable<VertexBuffer> cir) {
        ((ImmediateUploads.Immediate) cir.getReturnValue()).aetherion$markImmediate();
    }
}
