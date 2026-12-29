package com.NiceMan9018.AetherionCore.aetherion_core.mixin.render;

import com.NiceMan9018.AetherionCore.aetherion_core.gpu.vertex.FastQuadWriter;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.renderer.block.ModelBlockRenderer;
import net.minecraft.client.renderer.block.model.BakedQuad;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Phase 7.4b: block model quads into a plain buffer builder through {@link FastQuadWriter}: blocks
 * drawn as entities and block entities ({@code renderModel}: falling blocks, minecart contents,
 * pistons) and blocks meshed by vanilla ({@code putQuadData}).
 */
@Mixin(ModelBlockRenderer.class)
public abstract class ModelBlockRendererMixin {
    @WrapOperation(method = "putQuadData", at = @At(value = "INVOKE",
            target = "Lcom/mojang/blaze3d/vertex/VertexConsumer;putBulkData(Lcom/mojang/blaze3d/vertex/PoseStack$Pose;Lnet/minecraft/client/renderer/block/model/BakedQuad;[FFFFF[IIZ)V"))
    private void aetherion$fastQuad(VertexConsumer consumer, PoseStack.Pose pose, BakedQuad quad, float[] brightness,
                                    float red, float green, float blue, float alpha, int[] lightmap, int overlay,
                                    boolean readAlpha, Operation<Void> original) {
        if (!FastQuadWriter.put(consumer, pose, quad, brightness, red, green, blue, alpha, lightmap, 0, overlay, readAlpha)) {
            original.call(consumer, pose, quad, brightness, red, green, blue, alpha, lightmap, overlay, readAlpha);
        }
    }

    @WrapOperation(method = "renderQuadList", at = @At(value = "INVOKE",
            target = "Lcom/mojang/blaze3d/vertex/VertexConsumer;putBulkData(Lcom/mojang/blaze3d/vertex/PoseStack$Pose;Lnet/minecraft/client/renderer/block/model/BakedQuad;FFFFII)V"))
    private static void aetherion$fastModelQuad(VertexConsumer consumer, PoseStack.Pose pose, BakedQuad quad, float red,
                                                float green, float blue, float alpha, int light, int overlay,
                                                Operation<Void> original) {
        // Vanilla's 8-argument form: brightness 1 and readAlpha false.
        if (!FastQuadWriter.put(consumer, pose, quad, null, red, green, blue, alpha, null, light, overlay, false)) {
            original.call(consumer, pose, quad, red, green, blue, alpha, light, overlay);
        }
    }
}
