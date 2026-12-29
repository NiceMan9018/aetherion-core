package com.NiceMan9018.AetherionCore.aetherion_core.mixin.render;

import com.NiceMan9018.AetherionCore.aetherion_core.nativepack.NativePacks;
import com.NiceMan9018.AetherionCore.aetherion_core.shader.pipeline.PackPipelines;
import com.mojang.blaze3d.pipeline.RenderTarget;
import org.lwjgl.opengl.GL11C;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * A deleted texture lives on while a framebuffer that is not bound has it attached. Those of a shader pack have the game's depth
 * buffer, so the old one was still there when the game made its new one: after a change of the window's size or the GUI's, and for
 * the first portal. NVIDIA cards reject hidden pixels quickly for only so many pixels of depth buffers, about one of 1080p, and
 * every second new one came away without: a sixth of the frame rate under Complementary, by luck, until the next change.
 */
@Mixin(RenderTarget.class)
public abstract class RenderTargetMixin {
    @Shadow
    protected int depthBufferId;

    @Inject(method = "destroyBuffers", at = @At("HEAD"))
    private void aetherion$letGoOfDepth(CallbackInfo ci) {
        if (depthBufferId > 0 && (NativePacks.letGoOfDepth(depthBufferId) | PackPipelines.letGoOfDepth(depthBufferId))) {
            GL11C.glFinish(); // the frames the card has yet to draw keep it alive, too
        }
    }
}
