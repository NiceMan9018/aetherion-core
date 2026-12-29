package com.NiceMan9018.AetherionCore.aetherion_core.world;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.level.material.FogType;
import net.minecraft.world.phys.Vec3;

/**
 * Per-world values the shader pipeline reads (Phase 4 turns this into a uniform block).
 * One mutable instance per context, refilled each frame, so capturing allocates nothing.
 * Everything comes from <i>this</i> context's level, never from {@code Minecraft.level}.
 */
public final class WorldStateSnapshot {
    public ResourceKey<Level> dimension;
    public long gameTime;
    public long dayTime;
    public float timeOfDay;
    public float sunAngle;
    public int moonPhase;
    public float rainLevel;
    public float thunderLevel;
    public float skyDarken;
    public boolean hasSkyLight;
    public boolean hasCeiling;
    public FogType eyeMedium = FogType.NONE;
    public double cameraX;
    public double cameraY;
    public double cameraZ;

    /**
     * @param cameraPos  camera position in this level's space
     * @param eyeMedium  what the view of this level begins in: the fluid around the camera, or behind the portal
     */
    public void capture(ClientLevel level, float partialTick, Vec3 cameraPos, FogType eyeMedium) {
        dimension = level.dimension();
        gameTime = level.getGameTime();
        dayTime = level.getDayTime();
        timeOfDay = level.getTimeOfDay(partialTick);
        sunAngle = level.getSunAngle(partialTick);
        moonPhase = level.getMoonPhase();
        rainLevel = level.getRainLevel(partialTick);
        thunderLevel = level.getThunderLevel(partialTick);
        skyDarken = level.getSkyDarken(partialTick);
        hasSkyLight = level.dimensionType().hasSkyLight();
        hasCeiling = level.dimensionType().hasCeiling();
        cameraX = cameraPos.x;
        cameraY = cameraPos.y;
        cameraZ = cameraPos.z;
        this.eyeMedium = eyeMedium;
    }

    static FogType mediumAt(ClientLevel level, Vec3 pos) {
        BlockPos blockPos = BlockPos.containing(pos);
        if (!level.isLoaded(blockPos)) {
            return FogType.NONE;
        }
        FluidState fluid = level.getFluidState(blockPos);
        if (fluid.is(FluidTags.WATER) && pos.y < blockPos.getY() + fluid.getHeight(level, blockPos)) {
            return FogType.WATER;
        }
        if (fluid.is(FluidTags.LAVA) && pos.y < blockPos.getY() + fluid.getHeight(level, blockPos)) {
            return FogType.LAVA;
        }
        return level.getBlockState(blockPos).is(Blocks.POWDER_SNOW) ? FogType.POWDER_SNOW : FogType.NONE;
    }
}
