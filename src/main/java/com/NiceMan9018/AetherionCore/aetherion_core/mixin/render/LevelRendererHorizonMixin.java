package com.NiceMan9018.AetherionCore.aetherion_core.mixin.render;

import com.NiceMan9018.AetherionCore.aetherion_core.shader.PackDrawSettings;
import com.NiceMan9018.AetherionCore.aetherion_core.shader.ShaderPackManager;
import com.NiceMan9018.AetherionCore.aetherion_core.shader.pipeline.Horizon;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.DimensionSpecialEffects;
import net.minecraft.client.renderer.LevelRenderer;
import org.joml.Matrix4f;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * The horizon under a shader pack ({@link Horizon}). Apart from {@link LevelRendererSkyMixin} for its priority: hooks
 * at the same place run lowest first, and mods with a sky of their own (Astral Sorcery) cancel {@code renderSky} there.
 */
@Mixin(value = LevelRenderer.class, priority = 100)
public abstract class LevelRendererHorizonMixin {
    @Shadow private ClientLevel level;

    @Inject(method = "renderSky", at = @At("HEAD"))
    private void aetherion$horizon(Matrix4f frustumMatrix, Matrix4f projectionMatrix, float partialTick, Camera camera,
                                   boolean isFoggy, Runnable skyFogSetup, CallbackInfo ci) {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.levelRenderer == (Object) this && ShaderPackManager.current() != null && PackDrawSettings.sky()
                && (level.effects().skyType() == DimensionSpecialEffects.SkyType.NORMAL
                        || level.dimensionType().hasSkyLight())) {
            Horizon.draw(frustumMatrix, projectionMatrix, minecraft.options.getEffectiveRenderDistance());
        }
    }
}
