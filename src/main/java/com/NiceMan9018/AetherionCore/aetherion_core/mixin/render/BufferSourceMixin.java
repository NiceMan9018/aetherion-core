package com.NiceMan9018.AetherionCore.aetherion_core.mixin.render;

import com.NiceMan9018.AetherionCore.aetherion_core.shader.geometry.EntityBatches;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.VertexConsumer;
import java.util.SequencedMap;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** The entity loop's batches go into {@link EntityBatches}; types with a buffer of their own keep it. */
@Mixin(MultiBufferSource.BufferSource.class)
public abstract class BufferSourceMixin implements EntityBatches.Source {
    @Shadow
    @Final
    protected SequencedMap<RenderType, ByteBufferBuilder> fixedBuffers;

    @Unique
    private EntityBatches aetherion$batches;

    @Override
    public EntityBatches aetherion$batches() {
        if (aetherion$batches == null) {
            aetherion$batches = new EntityBatches();
        }
        return aetherion$batches;
    }

    @Inject(method = "getBuffer", at = @At("HEAD"), cancellable = true)
    private void aetherion$grouped(RenderType type, CallbackInfoReturnable<VertexConsumer> cir) {
        if (aetherion$batches != null && !fixedBuffers.containsKey(type)) {
            VertexConsumer buffer = aetherion$batches.buffer(type);
            if (buffer != null) {
                cir.setReturnValue(buffer);
            }
        }
    }

    /** Faces that point away need not be written into what draws only front faces. */
    @com.llamalad7.mixinextras.injector.ModifyExpressionValue(method = "getBuffer", at = @At(value = "NEW", target = "com/mojang/blaze3d/vertex/BufferBuilder"))
    private com.mojang.blaze3d.vertex.BufferBuilder aetherion$opened(com.mojang.blaze3d.vertex.BufferBuilder builder, RenderType type) {
        return com.mojang.blaze3d.systems.RenderSystem.isOnRenderThread() ? com.NiceMan9018.AetherionCore.aetherion_core.gpu.vertex.FastQuadWriter.opened(builder, type) : builder;
    }

    @Inject(method = "endLastBatch", at = @At("HEAD"))
    private void aetherion$endLoop(CallbackInfo ci) {
        if (aetherion$batches != null) {
            aetherion$batches.endLoop();
        }
    }

    /** A batch ended by name: what was collected comes first. */
    @Inject(method = "endBatch(Lnet/minecraft/client/renderer/RenderType;)V", at = @At("HEAD"))
    private void aetherion$endNamed(RenderType type, CallbackInfo ci) {
        if (aetherion$batches != null) {
            aetherion$batches.draw();
        }
    }
}
