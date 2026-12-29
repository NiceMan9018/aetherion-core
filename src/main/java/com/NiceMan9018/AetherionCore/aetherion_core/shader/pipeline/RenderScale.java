package com.NiceMan9018.AetherionCore.aetherion_core.shader.pipeline;

import com.NiceMan9018.AetherionCore.aetherion_core.AetherionConfig;
import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.blaze3d.platform.GlStateManager;
import javax.annotation.Nullable;
import net.minecraft.client.GraphicsStatus;
import net.minecraft.client.Minecraft;
import org.lwjgl.opengl.GL11C;
import org.lwjgl.opengl.GL30C;

/**
 * Phase 8.2: Internal Shader Render Scale. While a shader pack draws the world and the scale is below
 * 100 %, {@code GameRenderer.renderLevel} runs against a smaller main framebuffer: the mixin on
 * {@code Minecraft.getMainRenderTarget} hands out {@link #target} for the length of the level pass, so
 * the world, the pack's G-buffers and depth copies (sized from the main target), its composite and
 * final passes and {@code viewWidth}/{@code viewHeight} are all at the scaled size. Afterwards one
 * bilinear blit stretches the picture onto the real framebuffer, where the GUI is drawn at full size.
 * Not with Fabulous graphics (its transparency chain is sized to the window). Render thread only.
 */
public final class RenderScale {
    @Nullable
    private static TextureTarget target;
    /** The level pass is drawing into {@link #target} now. */
    private static boolean active;
    /** Frames drawn at a reduced scale (self-test). */
    public static int framesScaled;
    /** Times getMainRenderTarget handed out the scaled target (self-test). */
    public static int redirects;

    private RenderScale() {
    }

    /** The scale to use this frame, or 1 when the world is drawn at full size. */
    public static float scale() {
        int percent = AetherionConfig.shaderRenderScale;
        Minecraft minecraft = Minecraft.getInstance();
        if (percent >= 100 || percent <= 0 || !(PackPipelines.isActive() || com.NiceMan9018.AetherionCore.aetherion_core.nativepack.NativePacks.isActive()) || minecraft.level == null
                || minecraft.options.graphicsMode().get() == GraphicsStatus.FABULOUS) {
            return 1.0F;
        }
        return percent / 100.0F;
    }

    /** The scaled main framebuffer while the level pass runs, else null (the real one is used). */
    @Nullable
    public static RenderTarget current() {
        if (active) {
            redirects++;
            return target;
        }
        return null;
    }

    /** Before {@code renderLevel}: from here until {@link #end}, the world draws into the scaled target. */
    public static void begin(RenderTarget main) {
        float scale = scale();
        if (scale >= 1.0F) {
            return;
        }
        int width = Math.max(1, Math.round(main.width * scale));
        int height = Math.max(1, Math.round(main.height * scale));
        if (target == null) {
            target = new TextureTarget(width, height, true, Minecraft.ON_OSX);
        } else if (target.width != width || target.height != height) {
            target.resize(width, height, Minecraft.ON_OSX);
        }
        if (main.isStencilEnabled() && !target.isStencilEnabled()) {
            target.enableStencil(); // portals mark their pixels in the stencil (4a)
        }
        target.setClearColor(0.0F, 0.0F, 0.0F, 0.0F);
        active = true;
        framesScaled++;
        target.bindWrite(true);
    }

    /** After {@code renderLevel}: the scaled picture (and depth) stretched onto the real framebuffer. */
    public static void end(RenderTarget main) {
        if (!active) {
            return;
        }
        FramebufferBinding.restoreMain(); // a pending bind still goes to the scaled target
        active = false;
        GlStateManager._glBindFramebuffer(GL30C.GL_READ_FRAMEBUFFER, target.frameBufferId);
        GlStateManager._glBindFramebuffer(GL30C.GL_DRAW_FRAMEBUFFER, main.frameBufferId);
        GL30C.glBlitFramebuffer(0, 0, target.width, target.height, 0, 0, main.width, main.height,
                GL11C.GL_COLOR_BUFFER_BIT, GL11C.GL_LINEAR);
        // Depth must be copied with NEAREST; the formats are the same (both made by RenderTarget).
        GL30C.glBlitFramebuffer(0, 0, target.width, target.height, 0, 0, main.width, main.height,
                GL11C.GL_DEPTH_BUFFER_BIT, GL11C.GL_NEAREST);
        main.bindWrite(true);
    }

    /** Frees the scaled target (pack turned off or scale back at 100 %). */
    public static void releaseIfUnused() {
        if (target != null && !active && scale() >= 1.0F) {
            target.destroyBuffers();
            target = null;
        }
    }

    /** Self-test: the scaled target's size, or null when there is none. */
    @Nullable
    public static int[] size() {
        return target == null ? null : new int[]{target.width, target.height};
    }
}
