package com.NiceMan9018.AetherionCore.aetherion_core.mixin.render;

import com.NiceMan9018.AetherionCore.aetherion_core.gpu.vertex.FastQuadWriter;
import com.NiceMan9018.AetherionCore.aetherion_core.shader.geometry.DrawIds;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.entity.ItemRenderer;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** {@code currentRenderedItemId} for shader packs (Phase 4b.5c): see {@link DrawIds}. */
@Mixin(ItemRenderer.class)
public abstract class ItemRendererMixin {
    @Inject(method = "render(Lnet/minecraft/world/item/ItemStack;Lnet/minecraft/world/item/ItemDisplayContext;ZLcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/MultiBufferSource;IILnet/minecraft/client/resources/model/BakedModel;)V",
            at = @At("HEAD"))
    private void aetherion$begin(ItemStack stack, ItemDisplayContext context, boolean leftHand, PoseStack poseStack,
                                 MultiBufferSource bufferSource, int light, int overlay, BakedModel model, CallbackInfo ci) {
        DrawIds.beginItem(stack);
    }

    @Inject(method = "render(Lnet/minecraft/world/item/ItemStack;Lnet/minecraft/world/item/ItemDisplayContext;ZLcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/MultiBufferSource;IILnet/minecraft/client/resources/model/BakedModel;)V",
            at = @At("RETURN"))
    private void aetherion$end(ItemStack stack, ItemDisplayContext context, boolean leftHand, PoseStack poseStack,
                               MultiBufferSource bufferSource, int light, int overlay, BakedModel model, CallbackInfo ci) {
        DrawIds.endItem();
    }

    /** Phase 7.4b: item quads into a plain buffer builder through {@link FastQuadWriter}. */
    @WrapOperation(method = "renderQuadList", at = @At(value = "INVOKE",
            target = "Lcom/mojang/blaze3d/vertex/VertexConsumer;putBulkData(Lcom/mojang/blaze3d/vertex/PoseStack$Pose;Lnet/minecraft/client/renderer/block/model/BakedQuad;FFFFIIZ)V"))
    private void aetherion$fastQuad(VertexConsumer consumer, PoseStack.Pose pose, BakedQuad quad, float red, float green,
                                    float blue, float alpha, int light, int overlay, boolean readAlpha, Operation<Void> original) {
        if (!FastQuadWriter.put(consumer, pose, quad, null, red, green, blue, alpha, null, light, overlay, readAlpha)) {
            original.call(consumer, pose, quad, red, green, blue, alpha, light, overlay, readAlpha);
        }
    }
}
