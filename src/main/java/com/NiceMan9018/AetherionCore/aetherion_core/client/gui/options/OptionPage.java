package com.NiceMan9018.AetherionCore.aetherion_core.client.gui.options;

import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;
import javax.annotation.Nullable;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;

/**
 * One page. {@code parent} is the index of the page it is opened from ({@link OptionControl.Link}),
 * or -1 for a page listed in the sidebar. {@code icon} is drawn beside the sidebar tab (8.1), or null.
 */
public record OptionPage(Component title, List<OptionGroup> groups, int parent, @Nullable ItemStack icon) {
    public OptionPage {
        groups = List.copyOf(groups);
    }

    public OptionPage(Component title, List<OptionGroup> groups, int parent) {
        this(title, groups, parent, null);
    }

    public OptionPage(Component title, List<OptionGroup> groups) {
        this(title, groups, -1, null);
    }

    public Stream<OptionEntry<?>> entries() {
        return groups.stream().flatMap(group -> group.entries().stream());
    }

    public static Optional<OptionEntry<?>> find(List<OptionPage> pages, String id) {
        return pages.stream().flatMap(OptionPage::entries).filter(entry -> entry.id().equals(id)).findFirst();
    }
}
