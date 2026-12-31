package com.NiceMan9018.AetherionCore.aetherion_core.mixin.compat;

import com.NiceMan9018.AetherionCore.aetherion_core.nativepack.NativePacks;
import com.NiceMan9018.AetherionCore.aetherion_core.shader.ShaderPackManager;
import com.NiceMan9018.AetherionCore.aetherion_core.shader.pipeline.PackPipelines;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Phase 5.2: Flywheel (Create's instancing) switches its own renderer off while a shader pack is
 * in use, and lets the block entities fall back to vanilla's renderers, which Aetherion routes
 * through the pack's gbuffers programs. Flywheel only knows Iris and OptiFine; this tells it about
 * an Aetherion pack that draws the world. Flywheel re-chooses its backend on
 * {@code LevelRenderer.allChanged}, which {@link ShaderPackManager} calls when such a pack is
 * switched on or off. {@code @Pseudo}: skipped when Flywheel is not installed.
 */
@Pseudo
@Mixin(targets = "dev.engine_room.flywheel.impl.FlwLibLinkImpl", remap = false)
public abstract class FlywheelShaderStateMixin {
    @Inject(method = "isShaderPackInUse()Z", at = @At("HEAD"), cancellable = true, require = 0)
    private void aetherion$packInUse(CallbackInfoReturnable<Boolean> cir) {
        // A pack in Aetherion's own format draws the world into its own targets, over anything drawn
        // past it, so it counts as well.
        if (ShaderPackManager.routesGeometry() || NativePacks.current() != null) {
            cir.setReturnValue(true);
        }
    }

    @Inject(method = "isRenderingShadowPass()Z", at = @At("HEAD"), cancellable = true, require = 0)
    private void aetherion$shadowPass(CallbackInfoReturnable<Boolean> cir) {
        if (PackPipelines.inShadowPass()) {
            cir.setReturnValue(true);
        }
    }
}
