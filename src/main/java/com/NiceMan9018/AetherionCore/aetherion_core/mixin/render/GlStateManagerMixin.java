package com.NiceMan9018.AetherionCore.aetherion_core.mixin.render;

import com.NiceMan9018.AetherionCore.aetherion_core.shader.pipeline.FramebufferBinding;
import com.NiceMan9018.AetherionCore.aetherion_core.shader.pbr.PbrTextures;
import com.mojang.blaze3d.platform.GlStateManager;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Phase 7.2: tracks the bound draw framebuffer; a clear binds the main framebuffer back first ({@link FramebufferBinding}). */
@Mixin(value = GlStateManager.class, remap = false)
public abstract class GlStateManagerMixin {
    @Inject(method = "_glBindFramebuffer", at = @At("HEAD"))
    private static void aetherion$bound(int target, int framebuffer, CallbackInfo ci) {
        FramebufferBinding.bound(target, framebuffer);
    }

    @Inject(method = "_glDeleteFramebuffers", at = @At("HEAD"))
    private static void aetherion$deleted(int framebuffer, CallbackInfo ci) {
        FramebufferBinding.deleted(framebuffer);
    }

    /** IP.6: a deleted texture's normal and specular maps go with it. */
    @Inject(method = "_deleteTexture", at = @At("HEAD"))
    private static void aetherion$textureDeleted(int texture, CallbackInfo ci) {
        PbrTextures.onTextureDeleted(texture);
    }

    @Inject(method = "_deleteTextures", at = @At("HEAD"))
    private static void aetherion$texturesDeleted(int[] textures, CallbackInfo ci) {
        for (int texture : textures) {
            PbrTextures.onTextureDeleted(texture);
        }
    }

    @Inject(method = "_clear", at = @At("HEAD"))
    private static void aetherion$clear(int mask, boolean checkError, CallbackInfo ci) {
        FramebufferBinding.restoreMain();
    }
}
