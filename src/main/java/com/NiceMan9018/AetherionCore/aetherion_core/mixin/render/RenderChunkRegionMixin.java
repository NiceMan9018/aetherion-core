package com.NiceMan9018.AetherionCore.aetherion_core.mixin.render;

import com.NiceMan9018.AetherionCore.aetherion_core.chunk.compile.SectionCells;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import javax.annotation.Nullable;
import net.minecraft.client.renderer.chunk.RenderChunkRegion;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;

/** While Aetherion meshes a section, its blocks are read from the chunk copy once each ({@link SectionCells}). */
@Mixin(RenderChunkRegion.class)
public abstract class RenderChunkRegionMixin implements SectionCells.Holder {
    @Unique
    @Nullable
    private SectionCells aetherion$cells;

    @Override
    public SectionCells aetherion$cells() {
        return aetherion$cells;
    }

    @Override
    public void aetherion$setCells(@Nullable SectionCells cells) {
        aetherion$cells = cells;
    }

    @WrapOperation(method = {"getBlockState", "getFluidState"}, at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/chunk/RenderChunk;getBlockState(Lnet/minecraft/core/BlockPos;)Lnet/minecraft/world/level/block/state/BlockState;"))
    private BlockState aetherion$once(@Coerce Object chunk, BlockPos pos, Operation<BlockState> original) {
        SectionCells cells = aetherion$cells;
        int cell = cells == null ? -1 : cells.index(pos);
        if (cell < 0) {
            return original.call(chunk, pos);
        }
        BlockState state = cells.states[cell];
        if (state == null) {
            cells.states[cell] = state = original.call(chunk, pos);
        }
        return state;
    }
}
