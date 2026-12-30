package com.NiceMan9018.AetherionCore.aetherion_core.mixin.gui;

import com.NiceMan9018.AetherionCore.aetherion_core.client.gui.AnimatedLogo;
import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.neoforge.client.gui.widget.ScrollPanel;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Aetherion's page gets its moving banner and the room for it; every other mod's page stays as it is, with the 50 pixels
 * NeoForge gives a logo. Not required: only decoration.
 */
@Mixin(targets = "net.neoforged.neoforge.client.gui.ModListScreen$InfoPanel", remap = false)
public abstract class ModListInfoPanelMixin extends ScrollPanel {
    /** What the panel leaves free on both sides of the logo together (twice its PADDING). */
    @Unique
    private static final int AETHERION$SIDES = 12;

    private ModListInfoPanelMixin(Minecraft client, int width, int height, int top, int left) {
        super(client, width, height, top, left);
    }

    @ModifyExpressionValue(method = {"getContentHeight", "drawPanel"}, require = 0, at = @At(value = "CONSTANT", args = "intValue=50"))
    private int aetherion$logoHeight(int height) {
        return AnimatedLogo.selected ? AnimatedLogo.height(width - AETHERION$SIDES) : height;
    }

    /** Where the text begins, for the links in it. */
    @ModifyExpressionValue(method = "findTextLine", require = 0, at = @At(value = "CONSTANT", args = "doubleValue=50.0"))
    private double aetherion$textBelowLogo(double height) {
        return AnimatedLogo.selected ? AnimatedLogo.height(width - AETHERION$SIDES) : height;
    }

    @WrapOperation(method = "drawPanel", require = 0, at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/gui/GuiGraphics;blitInscribed(Lnet/minecraft/resources/ResourceLocation;IIIIIIZZ)V"))
    private void aetherion$animatedLogo(GuiGraphics graphics, ResourceLocation logo, int x, int y, int width, int height,
                                        int logoWidth, int logoHeight, boolean centerX, boolean centerY, Operation<Void> original) {
        if (AnimatedLogo.selected) {
            AnimatedLogo.draw(graphics, x, y, width);
        } else {
            original.call(graphics, logo, x, y, width, height, logoWidth, logoHeight, centerX, centerY);
        }
    }
}
