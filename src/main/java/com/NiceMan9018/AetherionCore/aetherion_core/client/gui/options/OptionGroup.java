package com.NiceMan9018.AetherionCore.aetherion_core.client.gui.options;

import java.util.List;
import net.minecraft.network.chat.Component;

/** A titled block of rows inside a page. */
public record OptionGroup(Component title, List<OptionEntry<?>> entries) {
    public OptionGroup {
        entries = List.copyOf(entries);
    }
}
