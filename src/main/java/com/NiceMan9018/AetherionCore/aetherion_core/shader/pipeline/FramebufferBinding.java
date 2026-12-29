package com.NiceMan9018.AetherionCore.aetherion_core.shader.pipeline;

import com.NiceMan9018.AetherionCore.aetherion_core.Aetherion_core;
import net.minecraft.client.Minecraft;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RenderFrameEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import org.lwjgl.opengl.GL30C;

/**
 * Phase 7.2: which framebuffer is bound for drawing, and the main framebuffer bound back only when
 * something needs it. A pack draw used to bind the main framebuffer after itself (vanilla expects
 * it) and the next pack draw bound the G-buffer again: two framebuffer switches per draw, a quarter
 * of the render thread's time in the world under Complementary. Now the G-buffer (or shadow
 * framebuffer) stays bound after a pack draw, and the main framebuffer is bound before anything
 * else that may draw: a vanilla shader or post effect applied, a clear, a {@code RenderLevelStageEvent}
 * for other mods, the end of the level and of the frame. Every bind through {@code GlStateManager}
 * updates the tracked binding; code that binds framebuffers with raw GL calls is not seen.
 * Render thread only.
 */
@EventBusSubscriber(modid = Aetherion_core.MODID, value = Dist.CLIENT)
public final class FramebufferBinding {
    /** The tracked draw framebuffer, or -1 when unknown. */
    private static int draw = -1;
    /** A pack draw left its framebuffer bound; the main one is bound before anything else draws. */
    private static boolean mainPending;

    private FramebufferBinding() {
    }

    /** {@code GlStateManager._glBindFramebuffer}. */
    public static void bound(int target, int framebuffer) {
        if (target == GL30C.GL_FRAMEBUFFER || target == GL30C.GL_DRAW_FRAMEBUFFER) {
            draw = framebuffer;
            mainPending = false;
        }
    }

    /** A deleted framebuffer that was bound leaves 0 bound. */
    public static void deleted(int framebuffer) {
        if (framebuffer == draw) {
            draw = 0;
        }
    }

    public static void delete(int framebuffer) {
        deleted(framebuffer);
        GL30C.glDeleteFramebuffers(framebuffer);
    }

    /** {@code ShaderInstance.apply}: any shader but a pack's draws into the main framebuffer. */
    public static void beforeShaderApply(Object shader) {
        if (!(shader instanceof PackShaderInstance || shader instanceof PackTargetShader)) {
            restoreMain();
        }
    }

    public static boolean isBound(int framebuffer) {
        return draw == framebuffer;
    }

    /** After a pack draw: its framebuffer stays bound. */
    public static void afterPackDraw() {
        mainPending = true;
    }

    /** Binds the main framebuffer if a pack draw left another one bound. */
    public static void restoreMain() {
        if (mainPending) {
            mainPending = false;
            Minecraft.getInstance().getMainRenderTarget().bindWrite(false);
        }
    }

    /** Other mods draw in these events and expect the main framebuffer. */
    @SubscribeEvent(priority = EventPriority.HIGHEST)
    static void onStage(RenderLevelStageEvent event) {
        restoreMain();
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    static void onFrameEnd(RenderFrameEvent.Post event) {
        restoreMain();
    }

    /** Self-test: whether the main framebuffer is waiting to be bound back. */
    public static boolean mainPending() {
        return mainPending;
    }
}
