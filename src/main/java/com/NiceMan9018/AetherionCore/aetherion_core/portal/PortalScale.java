package com.NiceMan9018.AetherionCore.aetherion_core.portal;

import com.NiceMan9018.AetherionCore.aetherion_core.AetherionConfig;
import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import javax.annotation.Nullable;
import net.minecraft.client.GraphicsStatus;
import net.minecraft.client.Minecraft;
import org.joml.Matrix4f;
import org.joml.Vector4f;
import org.lwjgl.opengl.GL11C;

/**
 * Phase 8.3: Portal Viewport Render Scale. Without a shader pack, a portal's world (its sky, terrain and
 * block entities) is drawn into an offscreen target at the scaled size, scissored to the portal's
 * rectangle on screen, then stretched (bilinear) into the main framebuffer under the portal's stencil
 * bit. While it draws, {@code Minecraft.getMainRenderTarget()} returns the offscreen target (see
 * {@code MinecraftRenderScaleMixin}), so vanilla render types that bind the main framebuffer stay on it.
 * Under a shader pack the scale applies to {@link PortalPictures} instead. Not with
 * Fabulous graphics (its translucent target is window-sized). Render thread only.
 */
public final class PortalScale {
    @Nullable
    private static TextureTarget target;
    private static boolean active;
    /** Portals drawn through the scaled target (self-test). */
    public static int portalsScaled;
    /** The last scissor rectangle in the scaled target (x, y, w, h; self-test). */
    public static final int[] lastScissor = new int[4];

    private static final Vector4f corner = new Vector4f();

    private PortalScale() {
    }

    /** The scale for portals this frame, or 1 when they are drawn at full size. */
    public static float scale(boolean packDraws) {
        int percent = AetherionConfig.portalRenderScale;
        if (percent >= 100 || percent <= 0 || packDraws
                || Minecraft.getInstance().options.graphicsMode().get() == GraphicsStatus.FABULOUS) {
            return 1.0F;
        }
        return percent / 100.0F;
    }

    /** The offscreen target while a portal's world draws into it, else null. */
    @Nullable
    public static RenderTarget current() {
        return active ? target : null;
    }

    /**
     * Before a portal's sky and world: binds the scaled target (cleared), scissored to the portal's
     * screen rectangle, stencil test off. Returns false (nothing changed) when the portal is drawn at
     * full size.
     *
     * @param corners the portal's 4 corners relative to the eye (x, y, z each)
     * @param viewProjection projection × the player's camera rotation
     */
    static boolean begin(RenderTarget main, float[] corners, Matrix4f viewProjection, boolean packDraws) {
        float scale = scale(packDraws);
        if (scale >= 1.0F) {
            return false;
        }
        int width = Math.max(1, Math.round(main.width * scale));
        int height = Math.max(1, Math.round(main.height * scale));
        if (target == null) {
            target = new TextureTarget(width, height, true, Minecraft.ON_OSX);
            target.setFilterMode(GL11C.GL_LINEAR);
        } else if (target.width != width || target.height != height) {
            target.resize(width, height, Minecraft.ON_OSX);
            target.setFilterMode(GL11C.GL_LINEAR);
        }
        scissorRect(corners, viewProjection, width, height);
        GL11C.glDisable(GL11C.GL_STENCIL_TEST);
        target.setClearColor(0.0F, 0.0F, 0.0F, 0.0F);
        target.clear(Minecraft.ON_OSX); // binds and unbinds it
        active = true;
        target.bindWrite(true); // and the viewport at its size
        RenderSystem.enableScissor(lastScissor[0], lastScissor[1], lastScissor[2], lastScissor[3]);
        portalsScaled++;
        return true;
    }

    /**
     * After the portal's world: the main framebuffer again, and the scaled picture stretched into the
     * portal's stencil pixels (colour only; the caller then writes the portal plane's depth).
     */
    static void end(RenderTarget main, int bit) {
        if (!active) {
            return;
        }
        RenderSystem.disableScissor();
        active = false;
        main.bindWrite(true);
        GL11C.glEnable(GL11C.GL_STENCIL_TEST);
        GlStateManager._stencilFunc(GL11C.GL_EQUAL, bit, 0xFF);
        GlStateManager._stencilOp(GL11C.GL_KEEP, GL11C.GL_KEEP, GL11C.GL_KEEP);
        target.blitToScreen(main.width, main.height, true);
        RenderSystem.enableDepthTest();
    }

    /**
     * The portal's bounding rectangle on screen, in the scaled target's pixels, 2 pixels wider on each
     * side (the stretch samples neighbours). The whole target when a corner is behind the camera.
     */
    private static void scissorRect(float[] corners, Matrix4f viewProjection, int width, int height) {
        float minX = Float.MAX_VALUE;
        float minY = Float.MAX_VALUE;
        float maxX = -Float.MAX_VALUE;
        float maxY = -Float.MAX_VALUE;
        boolean behind = false;
        for (int i = 0; i < 4; i++) {
            corner.set(corners[i * 3], corners[i * 3 + 1], corners[i * 3 + 2], 1.0F);
            viewProjection.transform(corner);
            if (corner.w <= 1.0E-4F) {
                behind = true;
                break;
            }
            float x = (corner.x / corner.w * 0.5F + 0.5F) * width;
            float y = (corner.y / corner.w * 0.5F + 0.5F) * height;
            minX = Math.min(minX, x);
            minY = Math.min(minY, y);
            maxX = Math.max(maxX, x);
            maxY = Math.max(maxY, y);
        }
        int x0 = behind ? 0 : Math.max(0, (int) Math.floor(minX) - 2);
        int y0 = behind ? 0 : Math.max(0, (int) Math.floor(minY) - 2);
        int x1 = behind ? width : Math.min(width, (int) Math.ceil(maxX) + 2);
        int y1 = behind ? height : Math.min(height, (int) Math.ceil(maxY) + 2);
        lastScissor[0] = x0;
        lastScissor[1] = y0;
        lastScissor[2] = Math.max(0, x1 - x0);
        lastScissor[3] = Math.max(0, y1 - y0);
    }

    /** After a failure while drawing a portal: the main framebuffer is the real one again. */
    static void abort() {
        if (active) {
            active = false;
            RenderSystem.disableScissor();
            Minecraft.getInstance().getMainRenderTarget().bindWrite(true);
        }
    }

    /** Frees the target when portals are back at full size. */
    public static void releaseIfUnused() {
        if (target != null && !active && AetherionConfig.portalRenderScale >= 100) {
            target.destroyBuffers();
            target = null;
        }
    }

    /** Self-test: the target's size, or null when there is none. */
    @Nullable
    public static int[] size() {
        return target == null ? null : new int[]{target.width, target.height};
    }
}
