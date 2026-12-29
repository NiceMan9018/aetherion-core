package com.NiceMan9018.AetherionCore.aetherion_core.mixin.render;

import com.NiceMan9018.AetherionCore.aetherion_core.shader.TerrainLighting;
import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import net.minecraft.client.renderer.block.LiquidBlockRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * B19: with a shader pack that has no {@code oldLighting}, fluids are drawn at full brightness in every
 * dimension, as with Iris. In the Nether an unshaded face still gets 0.9, and vanilla multiplies a
 * fluid's sides by it twice, so lava was too dark. Blocks keep the 0.9, which Iris leaves them too.
 */
@Mixin(LiquidBlockRenderer.class)
public abstract class LiquidBlockRendererMixin {
    @ModifyExpressionValue(method = "tesselate", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/level/BlockAndTintGetter;getShade(Lnet/minecraft/core/Direction;Z)F"))
    private float aetherion$fullBrightness(float shade) {
        return TerrainLighting.directionalShading() ? shade : 1.0F;
    }
}
