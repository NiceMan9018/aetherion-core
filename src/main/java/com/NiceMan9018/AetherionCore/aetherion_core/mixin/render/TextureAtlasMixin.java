package com.NiceMan9018.AetherionCore.aetherion_core.mixin.render;

import com.NiceMan9018.AetherionCore.aetherion_core.shader.pbr.PbrTextures;
import net.minecraft.client.renderer.texture.SpriteLoader;
import net.minecraft.client.renderer.texture.TextureAtlas;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** IP.6: keeps an atlas's normal and specular maps in step with it. */
@Mixin(TextureAtlas.class)
public abstract class TextureAtlasMixin {
    @Inject(method = "upload", at = @At("TAIL"))
    private void aetherion$stitched(SpriteLoader.Preparations preparations, CallbackInfo ci) {
        PbrTextures.onAtlasStitched((TextureAtlas) (Object) this);
    }

    @Inject(method = "cycleAnimationFrames", at = @At("TAIL"))
    private void aetherion$ticked(CallbackInfo ci) {
        PbrTextures.onAtlasTicked((TextureAtlas) (Object) this);
    }
}
