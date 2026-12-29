package com.NiceMan9018.AetherionCore.aetherion_core.mixin.accessor;

import com.mojang.blaze3d.vertex.VertexBuffer;
import net.minecraft.client.CloudStatus;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** What {@code portal.PortalSky} swaps to have vanilla draw another world's sky and clouds. */
@Mixin(LevelRenderer.class)
public interface LevelRendererAccessor {
    @Accessor("level")
    ClientLevel aetherion$getLevel();

    @Accessor("level")
    void aetherion$setLevel(ClientLevel level);

    @Accessor("destructionProgress")
    it.unimi.dsi.fastutil.longs.Long2ObjectMap<java.util.SortedSet<net.minecraft.server.level.BlockDestructionProgress>> aetherion$getDestructionProgress();

    @Accessor("rainSoundTime")
    int aetherion$getRainSoundTime();

    @Accessor("rainSoundTime")
    void aetherion$setRainSoundTime(int value);

    @org.spongepowered.asm.mixin.gen.Invoker("renderSnowAndRain")
    void aetherion$renderSnowAndRain(net.minecraft.client.renderer.LightTexture light, float partialTick, double x, double y, double z);

    @Accessor("cloudBuffer")
    VertexBuffer aetherion$getCloudBuffer();

    @Accessor("cloudBuffer")
    void aetherion$setCloudBuffer(VertexBuffer value);

    @Accessor("generateClouds")
    boolean aetherion$getGenerateClouds();

    @Accessor("generateClouds")
    void aetherion$setGenerateClouds(boolean value);

    @Accessor("prevCloudX")
    int aetherion$getPrevCloudX();

    @Accessor("prevCloudX")
    void aetherion$setPrevCloudX(int value);

    @Accessor("prevCloudY")
    int aetherion$getPrevCloudY();

    @Accessor("prevCloudY")
    void aetherion$setPrevCloudY(int value);

    @Accessor("prevCloudZ")
    int aetherion$getPrevCloudZ();

    @Accessor("prevCloudZ")
    void aetherion$setPrevCloudZ(int value);

    @Accessor("prevCloudColor")
    Vec3 aetherion$getPrevCloudColor();

    @Accessor("prevCloudColor")
    void aetherion$setPrevCloudColor(Vec3 value);

    @Accessor("prevCloudsType")
    CloudStatus aetherion$getPrevCloudsType();

    @Accessor("prevCloudsType")
    void aetherion$setPrevCloudsType(CloudStatus value);
}
