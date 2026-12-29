package com.NiceMan9018.AetherionCore.aetherion_core.mixin.render;

import com.NiceMan9018.AetherionCore.aetherion_core.mixin.accessor.ParticleAccessor;
import com.NiceMan9018.AetherionCore.aetherion_core.particle.ParticleCulling;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.Camera;
import net.minecraft.client.particle.Particle;
import java.util.function.Predicate;
import net.minecraft.client.particle.ParticleEngine;
import net.minecraft.client.particle.ParticleRenderType;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.world.phys.AABB;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Particle culling ({@link ParticleCulling}) in NeoForge's particle loop: the box the frustum tests,
 * the frustum test itself (counted), and each particle's draw (later culling steps skip it there).
 */
@Mixin(ParticleEngine.class)
public abstract class ParticleEngineMixin {
    private static final String RENDER = "render(Lnet/minecraft/client/renderer/LightTexture;Lnet/minecraft/client/Camera;"
            + "FLnet/minecraft/client/renderer/culling/Frustum;Ljava/util/function/Predicate;)V";

    @Inject(method = "tick", at = @At("HEAD"))
    private void aetherion$beginTick(CallbackInfo ci) {
        com.NiceMan9018.AetherionCore.aetherion_core.particle.ParticleCollision.beginTick();
    }

    @Inject(method = "tick", at = @At("RETURN"))
    private void aetherion$endTick(CallbackInfo ci) {
        com.NiceMan9018.AetherionCore.aetherion_core.particle.ParticleCollision.endTick();
    }

    @Inject(method = RENDER, at = @At("HEAD"))
    private void aetherion$beginRender(LightTexture lightTexture, Camera camera, float partialTick, Frustum frustum,
                                       Predicate<ParticleRenderType> renderTypePredicate, CallbackInfo ci) {
        ParticleCulling.beginRender((ParticleEngine) (Object) this, camera);
    }

    @WrapOperation(method = RENDER, at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/particle/Particle;getRenderBoundingBox(F)Lnet/minecraft/world/phys/AABB;"))
    private AABB aetherion$renderBox(Particle particle, float partialTick, Operation<AABB> original) {
        return ParticleCulling.renderBox(particle, original.call(particle, partialTick), partialTick);
    }

    @WrapOperation(method = RENDER, at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/culling/Frustum;isVisible(Lnet/minecraft/world/phys/AABB;)Z"))
    private boolean aetherion$frustum(Frustum frustum, AABB box, Operation<Boolean> original) {
        return ParticleCulling.frustumVisible(frustum, box, original);
    }

    @WrapOperation(method = RENDER, at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/particle/Particle;render(Lcom/mojang/blaze3d/vertex/VertexConsumer;Lnet/minecraft/client/Camera;F)V"))
    private void aetherion$draw(Particle particle, VertexConsumer buffer, Camera camera, float partialTick,
                                Operation<Void> original) {
        float factor = ParticleCulling.draw(particle, camera, partialTick);
        if (factor < 0.0F) {
            return;
        }
        if (factor >= 1.0F) {
            original.call(particle, buffer, camera, partialTick);
            return;
        }
        // Fading out: drawn with less alpha this frame only.
        ParticleAccessor p = (ParticleAccessor) particle;
        float alpha = p.aetherion$alpha();
        p.aetherion$setAlpha(alpha * factor);
        try {
            original.call(particle, buffer, camera, partialTick);
        } finally {
            p.aetherion$setAlpha(alpha);
        }
    }
}
