package com.NiceMan9018.AetherionCore.aetherion_core.client.gui;

import com.NiceMan9018.AetherionCore.aetherion_core.Aetherion_core;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.resources.ResourceLocation;

/**
 * Aetherion's banner in NeoForge's mod list, moving. NeoForge itself reads one still picture per mod
 * ({@code logoFile}), which stays the one to show wherever this does not draw.
 */
public final class AnimatedLogo {
    /** Four frames beside each other, twelve rows; made from {@code art/aetherion-banner-animated.pxo}. */
    private static final ResourceLocation SHEET = ResourceLocation.fromNamespaceAndPath(Aetherion_core.MODID, "textures/gui/animated_banner.png");
    private static final int COLUMNS = 4;
    private static final int FRAMES = 48;
    private static final int WIDTH = 376;
    private static final int HEIGHT = 96;
    private static final long FRAME_MILLIS = 83L;

    /** Whether the mod list shows Aetherion's page. */
    public static boolean selected;

    private AnimatedLogo() {
    }

    /**
     * GUI pixels per pixel of the picture. A whole number of screen pixels where the panel is wide enough, which keeps
     * the pixel art even; smaller than one screen pixel only when nothing else fits.
     */
    private static float scale(int width) {
        double guiScale = Minecraft.getInstance().getWindow().getGuiScale();
        double fitting = Math.min(1.0, (double) width / WIDTH) * guiScale;
        return (float) ((fitting >= 1.0 ? Math.floor(fitting) : fitting) / guiScale);
    }

    /** The height in GUI pixels that the banner takes in a panel with this much room. */
    public static int height(int width) {
        return (int) Math.ceil(HEIGHT * scale(width));
    }

    public static void draw(GuiGraphics graphics, int x, int y, int width) {
        int frame = (int) (Util.getMillis() / FRAME_MILLIS % FRAMES);
        float scale = scale(width);
        PoseStack pose = graphics.pose();
        pose.pushPose();
        pose.translate(x, y, 0.0F);
        pose.scale(scale, scale, 1.0F);
        graphics.blit(SHEET, 0, 0, WIDTH, HEIGHT, frame % COLUMNS * WIDTH, frame / COLUMNS * HEIGHT, WIDTH, HEIGHT,
                WIDTH * COLUMNS, HEIGHT * (FRAMES / COLUMNS));
        pose.popPose();
    }
}
