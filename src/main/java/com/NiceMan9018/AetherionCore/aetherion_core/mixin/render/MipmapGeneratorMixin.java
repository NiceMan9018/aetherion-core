package com.NiceMan9018.AetherionCore.aetherion_core.mixin.render;

import com.NiceMan9018.AetherionCore.aetherion_core.AetherionConfig;
import com.NiceMan9018.AetherionCore.aetherion_core.material.SpriteMipmaps;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.client.renderer.texture.MipmapGenerator;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Block textures' mipmaps by {@link SpriteMipmaps} (B21). Only with Aetherion's terrain, whose cutout
 * layers test alpha at 0.1: vanilla's test at 0.5 needs vanilla's mipmaps. Read when textures load.
 */
@Mixin(MipmapGenerator.class)
public abstract class MipmapGeneratorMixin {
    @WrapOperation(method = "generateMipLevels", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/texture/MipmapGenerator;alphaBlend(IIIIZ)I"))
    private static int aetherion$blend(int a, int b, int c, int d, boolean transparent, Operation<Integer> original) {
        return AetherionConfig.terrainRenderer ? SpriteMipmaps.blend(a, b, c, d) : original.call(a, b, c, d, transparent);
    }
}
