package com.NiceMan9018.AetherionCore.aetherion_core.mixin.render;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.sugar.Local;
import com.NiceMan9018.AetherionCore.aetherion_core.AetherionConfig;
import net.minecraft.client.renderer.chunk.RenderChunkRegion;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Leaf culling (7.4): vanilla draws every face between two leaf blocks, so a canopy is full of
 * faces nobody sees. While Aetherion meshes terrain, a leaf face is left out when it looks into at
 * least {@value #LAYERS} leaf blocks in a row. Canopies up to that thick look as in vanilla; in thicker
 * ones about 1 % of the sky still shows from below (with two layers, holes were plain to see: B15). Chunk meshing only ({@link RenderChunkRegion}).
 */
@Mixin(Block.class)
abstract class BlockFaceMixin {
    @Unique
    private static final int LAYERS = 4;

    /** On vanilla's first test rather than a cancellable callback: this runs for every face of every block. */
    @ModifyExpressionValue(method = "shouldRenderFace", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/level/block/state/BlockState;skipRendering(Lnet/minecraft/world/level/block/state/BlockState;Lnet/minecraft/core/Direction;)Z"))
    private static boolean aetherion$skipFace(boolean skip, BlockState state, BlockGetter level, BlockPos blockPos, Direction face,
                                              BlockPos neighborPos, @Local(ordinal = 1) BlockState neighbor) {
        if (skip || !(level instanceof RenderChunkRegion) || neighbor.isAir()) {
            return skip;
        }
        if (state.canOcclude() && neighbor.canOcclude() && state.isSolidRender(level, blockPos)
                && neighbor.isSolidRender(level, neighborPos)) {
            return true; // two full opaque cubes: vanilla finds the same in its cache of shape pairs
        }
        if (!AetherionConfig.leafCulling || !AetherionConfig.terrainRenderer
                || !aetherion$isLeaves(state) || !aetherion$isLeaves(neighbor)) {
            return false;
        }
        BlockPos.MutableBlockPos beyond = neighborPos.mutable();
        for (int i = 1; i < LAYERS; i++) {
            if (!aetherion$isLeaves(level.getBlockState(beyond.move(face)))) {
                return false;
            }
        }
        return true;
    }

    @Unique
    private static boolean aetherion$isLeaves(BlockState state) {
        return state.getBlock() instanceof LeavesBlock || state.is(BlockTags.LEAVES);
    }
}
