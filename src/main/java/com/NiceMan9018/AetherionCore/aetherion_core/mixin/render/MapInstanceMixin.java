package com.NiceMan9018.AetherionCore.aetherion_core.mixin.render;

import com.NiceMan9018.AetherionCore.aetherion_core.gpu.texture.MapAtlas;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.texture.DynamicTexture;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Slice;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** A map draws from the texture it shares with other maps ({@link MapAtlas}); its own stays up to date for other mods. */
@Mixin(targets = "net.minecraft.client.gui.MapRenderer$MapInstance")
public abstract class MapInstanceMixin {
    @Shadow
    @Final
    private DynamicTexture texture;

    @Unique
    private MapAtlas.Slot aetherion$slot;
    /** The shared texture shows what the map's own does. */
    @Unique
    private boolean aetherion$copied;
    @Unique
    private boolean aetherion$shared;

    @Inject(method = "updateTexture", at = @At("RETURN"))
    private void aetherion$changed(CallbackInfo ci) {
        aetherion$copied = false;
    }

    @WrapOperation(method = "draw", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/MultiBufferSource;getBuffer(Lnet/minecraft/client/renderer/RenderType;)Lcom/mojang/blaze3d/vertex/VertexConsumer;"),
            slice = @Slice(to = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/saveddata/maps/MapItemSavedData;getDecorations()Ljava/lang/Iterable;")))
    private VertexConsumer aetherion$sharedTexture(MultiBufferSource source, RenderType own, Operation<VertexConsumer> original) {
        aetherion$shared = false;
        if (MapAtlas.enabled()) {
            if (aetherion$slot == null) {
                aetherion$slot = MapAtlas.take();
                aetherion$copied = false;
            }
            if (!aetherion$copied && texture.getPixels() != null) {
                aetherion$slot.upload(texture.getPixels());
                aetherion$copied = true;
            }
            aetherion$shared = aetherion$copied;
        }
        return original.call(source, aetherion$shared ? aetherion$slot.type() : own);
    }

    @WrapOperation(method = "draw", at = @At(value = "INVOKE",
            target = "Lcom/mojang/blaze3d/vertex/VertexConsumer;setUv(FF)Lcom/mojang/blaze3d/vertex/VertexConsumer;"),
            slice = @Slice(to = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/saveddata/maps/MapItemSavedData;getDecorations()Ljava/lang/Iterable;")))
    private VertexConsumer aetherion$sharedPlace(VertexConsumer consumer, float u, float v, Operation<VertexConsumer> original) {
        return aetherion$shared ? original.call(consumer, aetherion$slot.u(u), aetherion$slot.v(v)) : original.call(consumer, u, v);
    }

    @Inject(method = "close", at = @At("HEAD"))
    private void aetherion$free(CallbackInfo ci) {
        if (aetherion$slot != null) {
            MapAtlas.free(aetherion$slot);
            aetherion$slot = null;
        }
    }
}
