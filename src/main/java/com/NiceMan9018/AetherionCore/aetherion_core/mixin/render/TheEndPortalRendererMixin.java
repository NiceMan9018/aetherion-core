package com.NiceMan9018.AetherionCore.aetherion_core.mixin.render;

import com.NiceMan9018.AetherionCore.aetherion_core.shader.pipeline.PackPipelines;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.Util;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.blockentity.TheEndPortalRenderer;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.entity.TheEndPortalBlockEntity;
import org.joml.Matrix4f;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * End portals and gateways under a shader pack: a textured surface with a direction and light. Vanilla's vertices are
 * positions only, its own shader makes the stars from those; a pack's {@code gbuffers_block} expects what every other
 * block entity has, and BSL drew plain white without. Not for packs in Aetherion's own format, which draw the stars
 * themselves.
 */
@Mixin(TheEndPortalRenderer.class)
public abstract class TheEndPortalRendererMixin {
    @Unique
    private static final String AETHERION$RENDER = "render(Lnet/minecraft/world/level/block/entity/TheEndPortalBlockEntity;F"
            + "Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/MultiBufferSource;II)V";
    /** Blocks the texture spans, and how long it takes to drift by all of it. */
    @Unique
    private static final int AETHERION$SPAN = 4;
    @Unique
    private static final long AETHERION$DRIFT_MILLIS = 100_000L;

    @Unique
    private int aetherion$light;

    @Inject(method = AETHERION$RENDER, at = @At("HEAD"))
    private void aetherion$rememberLight(TheEndPortalBlockEntity block, float partialTick, PoseStack pose, MultiBufferSource buffers,
                                         int light, int overlay, CallbackInfo ci) {
        aetherion$light = light;
    }

    @ModifyArg(method = AETHERION$RENDER, at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/MultiBufferSource;getBuffer(Lnet/minecraft/client/renderer/RenderType;)Lcom/mojang/blaze3d/vertex/VertexConsumer;"))
    private RenderType aetherion$textured(RenderType vanilla) {
        return PackPipelines.isActive() ? RenderType.entitySolid(TheEndPortalRenderer.END_PORTAL_LOCATION) : vanilla;
    }

    @Inject(method = "renderFace", at = @At("HEAD"), cancellable = true)
    private void aetherion$fullVertices(TheEndPortalBlockEntity block, Matrix4f pose, VertexConsumer consumer, float x0, float x1,
                                        float y0, float y1, float z0, float z1, float z2, float z3, Direction side, CallbackInfo ci) {
        if (!PackPipelines.isActive()) {
            return;
        }
        ci.cancel();
        if (block.shouldRenderFace(side)) {
            aetherion$vertex(block, pose, consumer, x0, y0, z0, side);
            aetherion$vertex(block, pose, consumer, x1, y0, z1, side);
            aetherion$vertex(block, pose, consumer, x1, y1, z2, side);
            aetherion$vertex(block, pose, consumer, x0, y1, z3, side);
        }
    }

    /** The texture runs on from block to block, along the two directions of the side. */
    @Unique
    private void aetherion$vertex(TheEndPortalBlockEntity block, Matrix4f pose, VertexConsumer consumer, float x, float y, float z, Direction side) {
        BlockPos at = block.getBlockPos();
        float worldX = Math.floorMod(at.getX(), AETHERION$SPAN) + x;
        float worldY = Math.floorMod(at.getY(), AETHERION$SPAN) + y;
        float worldZ = Math.floorMod(at.getZ(), AETHERION$SPAN) + z;
        float u = side.getAxis() == Direction.Axis.X ? worldZ : worldX;
        float v = side.getAxis() == Direction.Axis.Y ? worldZ : worldY;
        float drift = Util.getMillis() % AETHERION$DRIFT_MILLIS / (float) AETHERION$DRIFT_MILLIS;
        consumer.addVertex(pose, x, y, z)
                .setColor(0.12F, 0.24F, 0.3F, 1.0F)
                .setUv(u / AETHERION$SPAN, v / AETHERION$SPAN + drift)
                .setOverlay(OverlayTexture.NO_OVERLAY)
                .setLight(aetherion$light)
                .setNormal(side.getStepX(), side.getStepY(), side.getStepZ());
    }
}
