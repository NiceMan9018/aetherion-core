package com.NiceMan9018.AetherionCore.aetherion_core.mixin.render;

import com.NiceMan9018.AetherionCore.aetherion_core.portal.PortalSky;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.levelgen.Heightmap;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Rain and snow behind a portal: only on the far side of its exit. */
@Mixin(LevelRenderer.class)
public abstract class LevelRendererWeatherMixin {
    /** A column whose ground is above everything has no rain. */
    @WrapOperation(method = "renderSnowAndRain", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/level/Level;getHeight(Lnet/minecraft/world/level/levelgen/Heightmap$Types;II)I"))
    private int aetherion$beforeExit(Level level, Heightmap.Types type, int x, int z, Operation<Integer> original) {
        return PortalSky.columnHidden(x, z) ? Integer.MAX_VALUE : original.call(level, type, x, z);
    }
}
