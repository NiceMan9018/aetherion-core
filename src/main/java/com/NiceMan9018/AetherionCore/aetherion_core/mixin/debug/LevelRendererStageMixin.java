package com.NiceMan9018.AetherionCore.aetherion_core.mixin.debug;

import com.NiceMan9018.AetherionCore.aetherion_core.debug.StageProfiler;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.util.profiling.ProfilerFiller;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Phase 7.1: vanilla's profiler sections of renderLevel are the scene profile's stages ({@link StageProfiler}). */
@Mixin(LevelRenderer.class)
public abstract class LevelRendererStageMixin {
    @WrapOperation(method = "renderLevel", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/util/profiling/ProfilerFiller;popPush(Ljava/lang/String;)V"))
    private void aetherion$stage(ProfilerFiller profiler, String name, Operation<Void> original) {
        StageProfiler.stage(name);
        original.call(profiler, name);
    }

    @Inject(method = "renderLevel", at = @At("RETURN"))
    private void aetherion$levelEnd(CallbackInfo ci) {
        StageProfiler.stage("after level");
    }
}
