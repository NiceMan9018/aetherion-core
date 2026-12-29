package com.NiceMan9018.AetherionCore.aetherion_core.mixin.render;

import com.NiceMan9018.AetherionCore.aetherion_core.shader.PackDrawSettings;
import net.minecraft.client.CloudStatus;
import net.minecraft.client.OptionInstance;
import net.minecraft.client.Options;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** IP.3: the pack's {@code clouds} setting replaces the player's (from render distance 4, as vanilla). */
@Mixin(Options.class)
public abstract class OptionsCloudsMixin {
    @Shadow @Final private OptionInstance<Integer> renderDistance;

    @Inject(method = "getCloudsType", at = @At("HEAD"), cancellable = true)
    private void aetherion$clouds(CallbackInfoReturnable<CloudStatus> cir) {
        if (renderDistance.get() >= 4) {
            CloudStatus forced = PackDrawSettings.clouds();
            if (forced != null) {
                cir.setReturnValue(forced);
            }
        }
    }
}
