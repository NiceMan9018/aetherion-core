package com.NiceMan9018.AetherionCore.aetherion_core.mixin.accessor;

import net.minecraft.client.renderer.texture.TextureAtlas;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** An atlas's size, for normal and specular maps with the same layout (IP.6). */
@Mixin(TextureAtlas.class)
public interface TextureAtlasAccessor {
    @Accessor("width")
    int aetherion$width();

    @Accessor("height")
    int aetherion$height();

    @Accessor("mipLevel")
    int aetherion$mipLevel();
}
