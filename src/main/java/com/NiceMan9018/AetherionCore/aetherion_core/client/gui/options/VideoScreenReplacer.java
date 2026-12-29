package com.NiceMan9018.AetherionCore.aetherion_core.client.gui.options;

import com.NiceMan9018.AetherionCore.aetherion_core.Aetherion_core;
import com.NiceMan9018.AetherionCore.aetherion_core.mixin.accessor.OptionsSubScreenAccessor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.options.VideoSettingsScreen;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ScreenEvent;

/**
 * Opens {@link AetherionOptionsScreen} wherever the vanilla Video Settings screen would open.
 * Holding Shift while clicking "Video Settings..." keeps the vanilla screen, as an escape hatch.
 */
@EventBusSubscriber(modid = Aetherion_core.MODID, value = Dist.CLIENT)
public final class VideoScreenReplacer {
    private VideoScreenReplacer() {
    }

    @SubscribeEvent
    public static void onScreenOpening(ScreenEvent.Opening event) {
        if (event.getNewScreen() instanceof VideoSettingsScreen vanilla && !Screen.hasShiftDown()) {
            Screen parent = ((OptionsSubScreenAccessor) vanilla).aetherion$getLastScreen();
            event.setNewScreen(new AetherionOptionsScreen(parent));
        }
    }
}
