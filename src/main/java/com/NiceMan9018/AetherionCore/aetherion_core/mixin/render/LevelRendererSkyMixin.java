package com.NiceMan9018.AetherionCore.aetherion_core.mixin.render;

import com.NiceMan9018.AetherionCore.aetherion_core.shader.PackDrawSettings;
import com.NiceMan9018.AetherionCore.aetherion_core.shader.pipeline.PackPipelines;
import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.v2.WrapWithCondition;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.blaze3d.vertex.MeshData;
import com.mojang.blaze3d.vertex.VertexBuffer;
import net.minecraft.client.Camera;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.phys.Vec3;
import com.NiceMan9018.AetherionCore.aetherion_core.portal.PortalSky;
import net.minecraft.client.renderer.DimensionSpecialEffects;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.world.level.LevelHeightAccessor;
import org.joml.Matrix4f;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.Slice;

/** Sky and weather under a shader pack, as its {@code shaders.properties} says (IP.3). */
@Mixin(LevelRenderer.class)
public abstract class LevelRendererSkyMixin {
    @WrapWithCondition(method = "renderSky", at = @At(value = "INVOKE", ordinal = 0,
            target = "Lcom/mojang/blaze3d/vertex/VertexBuffer;drawWithShader(Lorg/joml/Matrix4f;Lorg/joml/Matrix4f;Lnet/minecraft/client/renderer/ShaderInstance;)V"),
            slice = @Slice(from = @At(value = "INVOKE",
                    target = "Lnet/minecraft/client/renderer/FogRenderer;levelFogColor()V")))
    private boolean aetherion$skyDisc(VertexBuffer buffer, Matrix4f modelView, Matrix4f projection, ShaderInstance shader) {
        return PackDrawSettings.sky();
    }

    @WrapOperation(method = "renderSky", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/DimensionSpecialEffects;getSunriseColor(FF)[F"))
    private float[] aetherion$sunrise(DimensionSpecialEffects effects, float time, float partialTick,
                                      Operation<float[]> original) {
        return PackDrawSettings.sky() ? original.call(effects, time, partialTick) : null;
    }

    /** A portal's sky (PortalSky) is seen from its virtual camera, not from the player. */
    @WrapOperation(method = "renderSky", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/Camera;getPosition()Lnet/minecraft/world/phys/Vec3;"))
    private Vec3 aetherion$skyPosition(Camera camera, Operation<Vec3> original) {
        Vec3 portal = PortalSky.position();
        return portal != null ? portal : original.call(camera);
    }

    @WrapOperation(method = "renderSky", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/player/LocalPlayer;getEyePosition(F)Lnet/minecraft/world/phys/Vec3;"))
    private Vec3 aetherion$skyEye(LocalPlayer player, float partialTick, Operation<Vec3> original) {
        Vec3 portal = PortalSky.position();
        return portal != null ? portal : original.call(player, partialTick);
    }

    /** Vanilla draws the void disc while the eyes are below this height. */
    @WrapOperation(method = "renderSky", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/multiplayer/ClientLevel$ClientLevelData;getHorizonHeight(Lnet/minecraft/world/level/LevelHeightAccessor;)D"))
    private double aetherion$voidDisc(ClientLevel.ClientLevelData data, LevelHeightAccessor height,
                                      Operation<Double> original) {
        return PackDrawSettings.sky() ? original.call(data, height) : Double.NEGATIVE_INFINITY;
    }

    @WrapOperation(method = "renderSky", at = @At(value = "INVOKE",
            target = "Lcom/mojang/blaze3d/vertex/BufferUploader;drawWithShader(Lcom/mojang/blaze3d/vertex/MeshData;)V"),
            slice = @Slice(
                    from = @At(value = "FIELD", target = "Lnet/minecraft/client/renderer/LevelRenderer;SUN_LOCATION:Lnet/minecraft/resources/ResourceLocation;"),
                    to = @At(value = "FIELD", target = "Lnet/minecraft/client/renderer/LevelRenderer;MOON_LOCATION:Lnet/minecraft/resources/ResourceLocation;")))
    private void aetherion$sun(MeshData mesh, Operation<Void> original) {
        if (PackDrawSettings.sun()) {
            original.call(mesh);
        } else {
            mesh.close();
        }
    }

    @WrapOperation(method = "renderSky", at = @At(value = "INVOKE",
            target = "Lcom/mojang/blaze3d/vertex/BufferUploader;drawWithShader(Lcom/mojang/blaze3d/vertex/MeshData;)V"),
            slice = @Slice(
                    from = @At(value = "FIELD", target = "Lnet/minecraft/client/renderer/LevelRenderer;MOON_LOCATION:Lnet/minecraft/resources/ResourceLocation;"),
                    to = @At(value = "INVOKE", target = "Lnet/minecraft/client/multiplayer/ClientLevel;getStarBrightness(F)F")))
    private void aetherion$moon(MeshData mesh, Operation<Void> original) {
        if (PackDrawSettings.moon()) {
            original.call(mesh);
        } else {
            mesh.close();
        }
    }

    @ModifyExpressionValue(method = "renderSky", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/multiplayer/ClientLevel;getStarBrightness(F)F"))
    private float aetherion$stars(float brightness) {
        return PackDrawSettings.stars() ? brightness : -0.1F;
    }

    @ModifyExpressionValue(method = "renderSky", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/GameRenderer;getPositionShader()Lnet/minecraft/client/renderer/ShaderInstance;"))
    private ShaderInstance aetherion$starShader(ShaderInstance vanilla) {
        return PackPipelines.starShader(vanilla);
    }

    @ModifyArg(method = "renderSnowAndRain", at = @At(value = "INVOKE", ordinal = 0, remap = false,
            target = "Lcom/mojang/blaze3d/systems/RenderSystem;depthMask(Z)V"))
    private boolean aetherion$rainDepth(boolean write) {
        return write || PackDrawSettings.rainDepth();
    }
}
