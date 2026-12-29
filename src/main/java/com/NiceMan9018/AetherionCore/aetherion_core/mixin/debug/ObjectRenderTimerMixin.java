package com.NiceMan9018.AetherionCore.aetherion_core.mixin.debug;

import com.NiceMan9018.AetherionCore.aetherion_core.debug.StageProfiler;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.entity.EntityRenderDispatcher;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Phase 7.1: CPU time per entity type ({@link StageProfiler}, scene profile only). */
@Mixin(EntityRenderDispatcher.class)
public abstract class ObjectRenderTimerMixin {
    @Inject(method = "render", at = @At("HEAD"))
    private <E extends Entity> void aetherion$begin(E entity, double x, double y, double z, float yaw, float partialTick,
                                                    PoseStack poseStack, MultiBufferSource buffers, int light, CallbackInfo ci) {
        StageProfiler.objectBegin();
    }

    @Inject(method = "render", at = @At("RETURN"))
    private <E extends Entity> void aetherion$end(E entity, double x, double y, double z, float yaw, float partialTick,
                                                  PoseStack poseStack, MultiBufferSource buffers, int light, CallbackInfo ci) {
        StageProfiler.objectEnd(entity.getType());
    }
}
