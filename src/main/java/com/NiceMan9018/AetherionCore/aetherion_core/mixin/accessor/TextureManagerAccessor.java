package com.NiceMan9018.AetherionCore.aetherion_core.mixin.accessor;

import java.util.Map;
import net.minecraft.client.renderer.texture.AbstractTexture;
import net.minecraft.client.renderer.texture.TextureManager;
import net.minecraft.resources.ResourceLocation;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** The textures by file, to find the file of a texture a draw uses (IP.6). */
@Mixin(TextureManager.class)
public interface TextureManagerAccessor {
    @Accessor("byPath")
    Map<ResourceLocation, AbstractTexture> aetherion$byPath();
}
