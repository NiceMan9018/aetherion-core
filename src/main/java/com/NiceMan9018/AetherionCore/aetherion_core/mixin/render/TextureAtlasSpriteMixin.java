package com.NiceMan9018.AetherionCore.aetherion_core.mixin.render;

import com.NiceMan9018.AetherionCore.aetherion_core.material.AnimatedSprites;
import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import net.minecraft.client.renderer.texture.SpriteContents;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;

/** Whoever asks where a sprite is in its atlas is about to draw it ({@link AnimatedSprites}). */
@Mixin(TextureAtlasSprite.class)
public abstract class TextureAtlasSpriteMixin {
    @Shadow
    @Final
    private SpriteContents contents;

    @ModifyReturnValue(method = {"getU0", "getU"}, at = @At("RETURN"))
    private float aetherion$used(float u) {
        ((AnimatedSprites) contents).aetherion$use();
        return u;
    }
}
