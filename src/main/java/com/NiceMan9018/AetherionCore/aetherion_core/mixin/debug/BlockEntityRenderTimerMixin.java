package com.NiceMan9018.AetherionCore.aetherion_core.mixin.debug;

import com.NiceMan9018.AetherionCore.aetherion_core.debug.StageProfiler;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderDispatcher;
import net.minecraft.world.level.block.entity.BlockEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Phase 7.1: CPU time per block entity type ({@link StageProfiler}, scene profile only). */
@Mixin(BlockEntityRenderDispatcher.class)
public abstract class BlockEntityRenderTimerMixin {
    @Inject(method = "render", at = @At("HEAD"))
    private <E extends BlockEntity> void aetherion$begin(E blockEntity, float partialTick, PoseStack poseStack,
                                                         MultiBufferSource buffers, CallbackInfo ci) {
        StageProfiler.objectBegin();
    }

    @Inject(method = "render", at = @At("RETURN"))
    private <E extends BlockEntity> void aetherion$end(E blockEntity, float partialTick, PoseStack poseStack,
                                                       MultiBufferSource buffers, CallbackInfo ci) {
        StageProfiler.objectEnd(blockEntity.getType());
    }
}
