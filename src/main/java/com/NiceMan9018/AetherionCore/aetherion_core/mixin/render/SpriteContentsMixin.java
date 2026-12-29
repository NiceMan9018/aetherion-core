package com.NiceMan9018.AetherionCore.aetherion_core.mixin.render;

import com.NiceMan9018.AetherionCore.aetherion_core.AetherionConfig;
import com.NiceMan9018.AetherionCore.aetherion_core.material.AnimatedSprites;
import com.NiceMan9018.AetherionCore.aetherion_core.material.OpaqueSprite;
import com.NiceMan9018.AetherionCore.aetherion_core.material.SpriteMipmaps;
import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.client.renderer.texture.SpriteContents;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Before a sprite's mipmaps are made, its transparent pixels get its average colour (B21). Also notes
 * whether it has any see-through pixel ({@link OpaqueSprite}).
 */
@Mixin(SpriteContents.class)
public abstract class SpriteContentsMixin implements OpaqueSprite, AnimatedSprites {
    @Shadow
    public NativeImage[] byMipLevel;

    @Unique
    private boolean aetherion$opaque;
    /** Written by any thread; only ever turns true. */
    @Unique
    private volatile boolean aetherion$used;

    @Inject(method = "<init>", at = @At("RETURN"))
    private void aetherion$scan(CallbackInfo ci) {
        aetherion$opaque = AetherionConfig.terrainRenderer && OpaqueSprite.scan(byMipLevel[0]);
    }

    @Override
    public boolean aetherion$opaque() {
        return aetherion$opaque;
    }

    @Override
    public void aetherion$use() {
        if (!aetherion$used && AnimatedSprites.watching()) {
            aetherion$used = true;
        }
    }

    @Override
    public void aetherion$pin() {
        aetherion$used = true;
    }

    @Override
    public boolean aetherion$used() {
        return aetherion$used;
    }

    @Inject(method = "increaseMipLevel", at = @At("HEAD"))
    private void aetherion$fillTransparent(int mipLevel, CallbackInfo ci) {
        if (AetherionConfig.terrainRenderer && mipLevel > 0 && byMipLevel.length == 1) {
            SpriteMipmaps.fillTransparent(byMipLevel[0]);
        }
    }
}
