package com.NiceMan9018.AetherionCore.aetherion_core.mixin.render;

import com.NiceMan9018.AetherionCore.aetherion_core.material.AnimatedSprites;
import net.minecraft.client.renderer.texture.SpriteContents;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;

/** Opens an animated texture's frames to {@link SpriteTickerMixin}. */
@Mixin(targets = "net.minecraft.client.renderer.texture.SpriteContents$AnimatedTexture")
public abstract class AnimatedTextureMixin implements AnimatedSprites.Frames {
    @Shadow
    @Final
    SpriteContents this$0;

    @Shadow
    abstract void uploadFrame(int x, int y, int frameIndex);

    @Override
    public SpriteContents aetherion$owner() {
        return this$0;
    }

    @Override
    public void aetherion$upload(int x, int y, int frame) {
        uploadFrame(x, y, frame);
    }
}
