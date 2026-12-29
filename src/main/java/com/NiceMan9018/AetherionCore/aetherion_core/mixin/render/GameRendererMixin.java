package com.NiceMan9018.AetherionCore.aetherion_core.mixin.render;

import com.NiceMan9018.AetherionCore.aetherion_core.shader.pipeline.HandPass;
import com.NiceMan9018.AetherionCore.aetherion_core.shader.pipeline.ViewBob;
import com.NiceMan9018.AetherionCore.aetherion_core.shader.ShaderPackManager;
import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.v2.WrapWithCondition;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.ItemInHandRenderer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.Minecraft;
import org.joml.Matrix4f;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Vanilla's hand after the level is skipped when a shader pack already drew it (Phase 4c.2).
 *
 * <p>View bobbing and the hurt tilt (2026-12-17, the user's report: reflections surge while walking
 * and settle when stopping): vanilla multiplies them into the projection matrix, which becomes the
 * pack's {@code gbufferProjection}. Packs rebuild view positions with {@code gbufferProjectionInverse}
 * and expect a plain perspective, so screen-space reflections, bloom and reprojection move with the
 * bob. While a pack is selected the bob goes into the camera matrix instead ({@code gbufferModelView}
 * = bob × rotation): projection × (bob × rotation) puts every vertex where (projection × bob) ×
 * rotation did, so the image is the same and the projection is clean. Not with nausea, whose warp
 * vanilla applies after the bob in the projection.
 */
@Mixin(GameRenderer.class)
public abstract class GameRendererMixin {
    @Unique
    private static final PoseStack aetherion$bob = new PoseStack();

    @Shadow
    private float fov;
    @Shadow
    private float oldFov;

    /**
     * Vanilla starts both at 0 and only ticks them in a world, so the first frames of the first world after a start
     * have a field of view of 0: a projection full of infinities, which switched the selected pack off.
     */
    @Inject(method = "<init>", at = @At("RETURN"))
    private void aetherion$startFov(CallbackInfo info) {
        fov = 1.0F;
        oldFov = 1.0F;
    }

    @Unique
    private static boolean aetherion$moveBob() {
        Minecraft minecraft = Minecraft.getInstance();
        return (ShaderPackManager.current() != null || com.NiceMan9018.AetherionCore.aetherion_core.nativepack.NativePacks.isActive())
                && minecraft.player != null
                && minecraft.player.spinningEffectIntensity == 0.0F && minecraft.player.oSpinningEffectIntensity == 0.0F;
    }

    /** Phase 8.2: the level pass at the Internal Shader Render Scale, stretched onto the window afterwards. */
    @WrapOperation(method = "render", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/GameRenderer;renderLevel(Lnet/minecraft/client/DeltaTracker;)V"))
    private void aetherion$scaledLevel(GameRenderer self, net.minecraft.client.DeltaTracker delta, Operation<Void> original) {
        com.mojang.blaze3d.pipeline.RenderTarget main = Minecraft.getInstance().getMainRenderTarget();
        com.NiceMan9018.AetherionCore.aetherion_core.shader.pipeline.RenderScale.begin(main);
        try {
            original.call(self, delta);
        } finally {
            com.NiceMan9018.AetherionCore.aetherion_core.shader.pipeline.RenderScale.end(main);
            com.NiceMan9018.AetherionCore.aetherion_core.shader.pipeline.RenderScale.releaseIfUnused();
        }
    }

    @ModifyExpressionValue(method = "renderLevel", at = @At(value = "NEW", target = "()Lcom/mojang/blaze3d/vertex/PoseStack;"))
    private PoseStack aetherion$bobStack(PoseStack original) {
        ViewBob.moved = aetherion$moveBob();
        if (!ViewBob.moved) {
            return original;
        }
        aetherion$bob.last().pose().identity();
        aetherion$bob.last().normal().identity();
        return original; // stays identity: bobHurt / bobView below write into aetherion$bob instead
    }

    @WrapOperation(method = "renderLevel", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/GameRenderer;bobHurt(Lcom/mojang/blaze3d/vertex/PoseStack;F)V"))
    private void aetherion$bobHurt(GameRenderer self, PoseStack stack, float partialTick, Operation<Void> original) {
        original.call(self, ViewBob.moved ? aetherion$bob : stack, partialTick);
    }

    @WrapOperation(method = "renderLevel", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/GameRenderer;bobView(Lcom/mojang/blaze3d/vertex/PoseStack;F)V"))
    private void aetherion$bobView(GameRenderer self, PoseStack stack, float partialTick, Operation<Void> original) {
        original.call(self, ViewBob.moved ? aetherion$bob : stack, partialTick);
    }

    @ModifyArg(method = "renderLevel", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/LevelRenderer;renderLevel(Lnet/minecraft/client/DeltaTracker;ZLnet/minecraft/client/Camera;Lnet/minecraft/client/renderer/GameRenderer;Lnet/minecraft/client/renderer/LightTexture;Lorg/joml/Matrix4f;Lorg/joml/Matrix4f;)V"),
            index = 5)
    private Matrix4f aetherion$bobInModelView(Matrix4f rotation) {
        if (!ViewBob.moved) {
            return rotation;
        }
        ViewBob.bob.set(aetherion$bob.last().pose());
        return new Matrix4f(aetherion$bob.last().pose()).mul(rotation);
    }
    @WrapWithCondition(method = "renderItemInHand", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/ItemInHandRenderer;renderHandsWithItems(FLcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/MultiBufferSource$BufferSource;Lnet/minecraft/client/player/LocalPlayer;I)V"))
    private boolean aetherion$vanillaHand(ItemInHandRenderer renderer, float partialTick, PoseStack poseStack,
                                          MultiBufferSource.BufferSource buffer, LocalPlayer player, int light) {
        return !HandPass.drewThisFrame();
    }
}
