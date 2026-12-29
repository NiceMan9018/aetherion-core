package com.NiceMan9018.AetherionCore.aetherion_core.mixin.world;

import com.NiceMan9018.AetherionCore.aetherion_core.shader.TerrainLighting;
import net.minecraft.world.level.block.state.BlockBehaviour;
import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * IP.2: a shader pack's {@code ambientOcclusionLevel} scales vanilla's ambient occlusion, as Iris
 * does: the shade brightness {@code b} a block casts on its neighbours' corners becomes
 * {@code 1 - level * (1 - b)}. Level 1 (no pack, or the pack's default) leaves it unchanged.
 */
@Mixin(BlockBehaviour.BlockStateBase.class)
public abstract class BlockShadeBrightnessMixin {
    @ModifyReturnValue(method = "getShadeBrightness", at = @At("RETURN"))
    private float aetherion$aoLevel(float brightness) {
        float ao = TerrainLighting.ambientOcclusionLevel();
        return ao == 1.0F ? brightness : 1.0F - ao * (1.0F - brightness);
    }
}
