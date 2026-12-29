package com.NiceMan9018.AetherionCore.aetherion_core.mixin.render;

import com.NiceMan9018.AetherionCore.aetherion_core.shader.pipeline.PackPipelines;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.entity.EntityRenderDispatcher;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.LevelReader;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** B14: no round vanilla shadows under entities while the pack draws real ones, as in Iris. */
@Mixin(EntityRenderDispatcher.class)
public abstract class EntityShadowMixin {
    @Inject(method = "renderShadow", at = @At("HEAD"), cancellable = true)
    private static void aetherion$noRoundShadow(PoseStack pose, MultiBufferSource buffers, Entity entity, float weight,
                                                float partialTick, LevelReader level, float size, CallbackInfo ci) {
        if (PackPipelines.replacesEntityShadows() || com.NiceMan9018.AetherionCore.aetherion_core.nativepack.NativePacks.replacesEntityShadows()) {
            PackPipelines.roundShadowsLeftOut++;
            ci.cancel();
        } else {
            PackPipelines.roundShadowsDrawn++;
        }
    }
}
