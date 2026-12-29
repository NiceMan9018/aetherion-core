package com.NiceMan9018.AetherionCore.aetherion_core.mixin.world;

import com.NiceMan9018.AetherionCore.aetherion_core.world.WorldContextManager;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.multiplayer.ClientLevel;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** No loading screen, and no extra frame showing it, for a world that is already there (see {@link WorldContextManager#arriving}). */
@Mixin(Minecraft.class)
public abstract class MinecraftSetLevelMixin {
    @WrapOperation(method = "setLevel", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/Minecraft;updateScreenAndTick(Lnet/minecraft/client/gui/screens/Screen;)V"))
    private void aetherion$noLoadingScreen(Minecraft minecraft, Screen screen, Operation<Void> original, @Local(argsOnly = true) ClientLevel level) {
        if (WorldContextManager.get().arriving(level)) {
            // What is left of it without the screen: the old world's sounds end, and nothing is looked through until the player is there.
            if (!WorldContextManager.get().arrivingWithin()) {
                minecraft.getSoundManager().stop();
            }
            minecraft.cameraEntity = null;
        } else {
            original.call(minecraft, screen);
        }
    }
}
