package com.NiceMan9018.AetherionCore.aetherion_core.mixin.debug;

import com.NiceMan9018.AetherionCore.aetherion_core.debug.FrameCounters;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.MeshData;
import com.mojang.blaze3d.vertex.VertexBuffer;
import java.nio.ByteBuffer;
import javax.annotation.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Counts vanilla's draw calls and the bytes its vertex buffers hold (benchmark, {@link FrameCounters}). */
@Mixin(VertexBuffer.class)
public abstract class VertexBufferCounterMixin {
    @Unique
    private long aetherion$vertexBytes;
    @Unique
    private long aetherion$indexBytes;

    @Inject(method = "draw", at = @At("HEAD"))
    private void aetherion$countDraw(CallbackInfo ci) {
        FrameCounters.vanillaDraws++;
    }

    @Inject(method = "uploadVertexBuffer", at = @At("HEAD"))
    private void aetherion$vertexBytes(MeshData.DrawState state, @Nullable ByteBuffer buffer,
            CallbackInfoReturnable<?> cir) {
        if (buffer != null) {
            FrameCounters.vanillaBufferBytes += buffer.remaining() - aetherion$vertexBytes;
            aetherion$vertexBytes = buffer.remaining();
        }
    }

    @Inject(method = "uploadIndexBuffer(Lcom/mojang/blaze3d/vertex/MeshData$DrawState;Ljava/nio/ByteBuffer;)Lcom/mojang/blaze3d/systems/RenderSystem$AutoStorageIndexBuffer;",
            at = @At("HEAD"))
    private void aetherion$indexBytes(MeshData.DrawState state, @Nullable ByteBuffer buffer, CallbackInfoReturnable<?> cir) {
        // With no buffer, vanilla uses a shared sequential index buffer; its own buffer keeps the old data.
        if (buffer != null) {
            FrameCounters.vanillaBufferBytes += buffer.remaining() - aetherion$indexBytes;
            aetherion$indexBytes = buffer.remaining();
        }
    }

    @Inject(method = "uploadIndexBuffer(Lcom/mojang/blaze3d/vertex/ByteBufferBuilder$Result;)V", at = @At("HEAD"))
    private void aetherion$indexResult(ByteBufferBuilder.Result result, CallbackInfo ci) {
        long bytes = result.byteBuffer().remaining();
        FrameCounters.vanillaBufferBytes += bytes - aetherion$indexBytes;
        aetherion$indexBytes = bytes;
    }

    @Inject(method = "close", at = @At("HEAD"))
    private void aetherion$released(CallbackInfo ci) {
        FrameCounters.vanillaBufferBytes -= aetherion$vertexBytes + aetherion$indexBytes;
        aetherion$vertexBytes = 0;
        aetherion$indexBytes = 0;
    }
}
