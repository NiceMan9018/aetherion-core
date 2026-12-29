package com.NiceMan9018.AetherionCore.aetherion_core.mixin.render;

import com.NiceMan9018.AetherionCore.aetherion_core.shader.geometry.DrawIds;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderDispatcher;
import net.minecraft.world.level.block.entity.BlockEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** {@code blockEntityId} for shader packs (Phase 4b.5c): see {@link DrawIds}. */
@Mixin(BlockEntityRenderDispatcher.class)
public abstract class BlockEntityRenderDispatcherMixin {
    @Inject(method = "render", at = @At("HEAD"))
    private <E extends BlockEntity> void aetherion$begin(E blockEntity, float partialTick, PoseStack poseStack,
                                                        MultiBufferSource bufferSource, CallbackInfo ci) {
        DrawIds.beginBlockEntity(blockEntity);
    }

    @Inject(method = "render", at = @At("RETURN"))
    private <E extends BlockEntity> void aetherion$end(E blockEntity, float partialTick, PoseStack poseStack,
                                                      MultiBufferSource bufferSource, CallbackInfo ci) {
        DrawIds.endBlockEntity();
    }
}
