package com.NiceMan9018.AetherionCore.aetherion_core.mixin.render;

import com.NiceMan9018.AetherionCore.aetherion_core.material.AnimatedSprites;
import com.llamalad7.mixinextras.injector.v2.WrapWithCondition;
import net.minecraft.client.renderer.texture.SpriteContents;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Animated textures nothing has used yet count their frames without uploading them ({@link AnimatedSprites}). */
@Mixin(targets = "net.minecraft.client.renderer.texture.SpriteContents$Ticker")
public abstract class SpriteTickerMixin {
    @Unique
    private AnimatedSprites.Frames aetherion$frames;
    /** The frame the atlas should show but does not, or -1. */
    @Unique
    private int aetherion$missed = -1;

    @Inject(method = "<init>", at = @At("RETURN"))
    private void aetherion$keepFrames(SpriteContents owner, @Coerce Object frames, @Coerce Object interpolation, CallbackInfo ci) {
        aetherion$frames = (AnimatedSprites.Frames) frames;
    }

    @Inject(method = "tickAndUpload", at = @At("HEAD"))
    private void aetherion$catchUp(int x, int y, CallbackInfo ci) {
        if (aetherion$missed >= 0 && !AnimatedSprites.idle(aetherion$frames.aetherion$owner())) {
            aetherion$frames.aetherion$upload(x, y, aetherion$missed);
            aetherion$missed = -1;
        }
    }

    @WrapWithCondition(method = "tickAndUpload", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/texture/SpriteContents$AnimatedTexture;uploadFrame(III)V"))
    private boolean aetherion$uploadFrame(@Coerce Object frames, int x, int y, int frame) {
        if (AnimatedSprites.idle(aetherion$frames.aetherion$owner())) {
            aetherion$missed = frame;
            return false;
        }
        return true;
    }

    /** The steps between two frames; the next one after the texture is used shows it right again. */
    @WrapWithCondition(method = "tickAndUpload", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/texture/SpriteContents$InterpolationData;uploadInterpolatedFrame(IILnet/minecraft/client/renderer/texture/SpriteContents$Ticker;)V"))
    private boolean aetherion$uploadStep(@Coerce Object interpolation, int x, int y, @Coerce Object ticker) {
        return !AnimatedSprites.idle(aetherion$frames.aetherion$owner());
    }
}
