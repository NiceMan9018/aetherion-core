package com.NiceMan9018.AetherionCore.aetherion_core.client.gui.options;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractButton;
import net.minecraft.client.gui.narration.NarrationElementOutput;
import net.minecraft.network.chat.Component;

/** A borderless dark button matching the settings screen's flat style. */
final class FlatButton extends AbstractButton {
    private final Runnable action;

    FlatButton(int x, int y, int width, int height, Component message, Runnable action) {
        super(x, y, width, height, message);
        this.action = action;
    }

    @Override
    public void onPress() {
        action.run();
    }

    @Override
    protected void renderWidget(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        int background;
        if (!active) {
            background = Theme.BUTTON_DISABLED;
        } else if (isHoveredOrFocused()) {
            background = Theme.BUTTON_HOVER;
        } else {
            background = Theme.BUTTON;
        }
        graphics.fill(getX(), getY(), getX() + width, getY() + height, background);
        graphics.renderOutline(getX(), getY(), width, height,
                active && (isFocused() || isHovered()) ? Theme.ACCENT : Theme.BORDER);
        int color = active ? Theme.TEXT : Theme.TEXT_DISABLED;
        graphics.drawCenteredString(Minecraft.getInstance().font, getMessage(), getX() + width / 2, getY() + (height - 8) / 2, color);
    }

    @Override
    protected void updateWidgetNarration(NarrationElementOutput output) {
        defaultButtonNarrationText(output);
    }
}
