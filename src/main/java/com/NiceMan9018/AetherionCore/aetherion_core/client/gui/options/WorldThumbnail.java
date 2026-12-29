package com.NiceMan9018.AetherionCore.aetherion_core.client.gui.options;

import com.NiceMan9018.AetherionCore.aetherion_core.Aetherion_core;
import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.blaze3d.platform.GlStateManager;
import javax.annotation.Nullable;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.AbstractTexture;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.ResourceManager;
import net.neoforged.neoforge.client.event.RenderGuiEvent;
import net.neoforged.neoforge.common.NeoForge;
import org.lwjgl.opengl.GL11C;
import org.lwjgl.opengl.GL30C;

/**
 * 8.1: the live world picture in the settings screen's right pane. Once a frame, while the screen is
 * open, the finished world (shader pack output included) is copied into a small texture, before the
 * HUD and the menu blur are drawn over it. One downscaling blit; nothing while the screen is closed.
 * Render thread only.
 */
final class WorldThumbnail {
    static final ResourceLocation LOCATION = ResourceLocation.fromNamespaceAndPath(Aetherion_core.MODID, "options_world_thumbnail");

    @Nullable
    private static TextureTarget target;
    private static boolean registered;
    private static boolean listening;
    /** The HUD hook copied this frame already (the screen copies only when it did not, e.g. with F1). */
    private static boolean copiedBeforeHud;
    private static boolean hasPicture;

    private WorldThumbnail() {
    }

    /** The texture the target's colour attachment is drawn through ({@code GuiGraphics.blit} wants a location). */
    private static final class Texture extends AbstractTexture {
        @Override
        public void load(ResourceManager manager) {
        }

        @Override
        public int getId() {
            return target != null ? target.getColorTextureId() : 0;
        }

        @Override
        public void releaseId() {
            // The colour attachment belongs to the render target.
        }
    }

    /** Called by the screen each frame before it draws its background; copies now if the HUD hook did not. */
    static void beginScreenFrame(int width, int height) {
        if (!listening) {
            listening = true;
            NeoForge.EVENT_BUS.addListener(WorldThumbnail::onGuiPre);
        }
        if (!copiedBeforeHud || target == null || target.width != width || target.height != height) {
            capture(width, height);
        }
        copiedBeforeHud = false;
    }

    /** Before the HUD: the frame holds only the world. */
    private static void onGuiPre(RenderGuiEvent.Pre event) {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.screen instanceof AetherionOptionsScreen && target != null) {
            capture(target.width, target.height);
            copiedBeforeHud = true;
        }
    }

    private static void capture(int width, int height) {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.level == null || width <= 0 || height <= 0) {
            return;
        }
        if (target == null) {
            target = new TextureTarget(width, height, false, Minecraft.ON_OSX);
            target.setFilterMode(GL11C.GL_LINEAR);
        } else if (target.width != width || target.height != height) {
            target.resize(width, height, Minecraft.ON_OSX);
            target.setFilterMode(GL11C.GL_LINEAR);
        }
        if (!registered) {
            minecraft.getTextureManager().register(LOCATION, new Texture());
            registered = true;
        }
        RenderTarget main = minecraft.getMainRenderTarget();
        int read = GL11C.glGetInteger(GL30C.GL_READ_FRAMEBUFFER_BINDING);
        int draw = GL11C.glGetInteger(GL30C.GL_DRAW_FRAMEBUFFER_BINDING);
        GlStateManager._glBindFramebuffer(GL30C.GL_READ_FRAMEBUFFER, main.frameBufferId);
        GlStateManager._glBindFramebuffer(GL30C.GL_DRAW_FRAMEBUFFER, target.frameBufferId);
        // Flipped (dst y from height to 0): GUI quads read v = 0 at the top.
        GL30C.glBlitFramebuffer(0, 0, main.width, main.height, 0, height, width, 0, GL11C.GL_COLOR_BUFFER_BIT, GL11C.GL_LINEAR);
        GlStateManager._glBindFramebuffer(GL30C.GL_READ_FRAMEBUFFER, read);
        GlStateManager._glBindFramebuffer(GL30C.GL_DRAW_FRAMEBUFFER, draw);
        hasPicture = true;
    }

    /** Whether there is a picture (a world is loaded and a frame was copied). */
    static boolean available() {
        return target != null && Minecraft.getInstance().level != null && hasPicture;
    }

    /** Frees the GPU memory when the screen closes. */
    static void release() {
        if (target != null) {
            target.destroyBuffers();
            target = null;
        }
        hasPicture = false;
        copiedBeforeHud = false;
    }
}
