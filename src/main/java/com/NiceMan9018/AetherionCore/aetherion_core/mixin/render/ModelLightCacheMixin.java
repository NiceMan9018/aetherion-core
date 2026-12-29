package com.NiceMan9018.AetherionCore.aetherion_core.mixin.render;

import com.NiceMan9018.AetherionCore.aetherion_core.chunk.compile.SectionCells;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.BlockAndTintGetter;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;

/** Smooth lighting's cache, for a section Aetherion meshes: all of its blocks instead of the last 100. */
@Mixin(targets = "net.minecraft.client.renderer.block.ModelBlockRenderer$Cache")
public abstract class ModelLightCacheMixin {
    @WrapMethod(method = "getLightColor")
    private int aetherion$light(BlockState state, BlockAndTintGetter level, BlockPos pos, Operation<Integer> original) {
        SectionCells cells = level instanceof SectionCells.Holder holder ? holder.aetherion$cells() : null;
        int cell = cells == null ? -1 : cells.index(pos);
        if (cell < 0) {
            return original.call(state, level, pos);
        }
        int light = cells.light[cell];
        if (!SectionCells.known(light)) {
            cells.light[cell] = light = LevelRenderer.getLightColor(level, state, pos);
        }
        return light;
    }

    @WrapMethod(method = "getShadeBrightness")
    private float aetherion$shade(BlockState state, BlockAndTintGetter level, BlockPos pos, Operation<Float> original) {
        SectionCells cells = level instanceof SectionCells.Holder holder ? holder.aetherion$cells() : null;
        int cell = cells == null ? -1 : cells.index(pos);
        if (cell < 0) {
            return original.call(state, level, pos);
        }
        float shade = cells.shade[cell];
        if (Float.isNaN(shade)) {
            cells.shade[cell] = shade = state.getShadeBrightness(level, pos);
        }
        return shade;
    }
}
