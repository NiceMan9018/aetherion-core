package com.NiceMan9018.AetherionCore.aetherion_core.mixin.render;

import com.NiceMan9018.AetherionCore.aetherion_core.material.AnimatedSprites;
import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;

/** A quad's vertices hold its texture coordinates: whoever reads them is about to draw its sprite ({@link AnimatedSprites}). */
@Mixin(BakedQuad.class)
public abstract class BakedQuadMixin {
    @Shadow
    @Final
    protected TextureAtlasSprite sprite;

    @ModifyReturnValue(method = "getVertices", at = @At("RETURN"))
    private int[] aetherion$used(int[] vertices) {
        if (sprite != null) {
            ((AnimatedSprites) sprite.contents()).aetherion$use();
        }
        return vertices;
    }
}
