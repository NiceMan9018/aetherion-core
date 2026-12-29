package com.NiceMan9018.AetherionCore.aetherion_core.client.gui.options;

import com.NiceMan9018.AetherionCore.aetherion_core.nativepack.NativePack;
import com.NiceMan9018.AetherionCore.aetherion_core.nativepack.NativePacks;
import com.NiceMan9018.AetherionCore.aetherion_core.nativepack.PackManifest;
import com.NiceMan9018.AetherionCore.aetherion_core.shader.ShaderPackManager;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import javax.annotation.Nullable;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;

/**
 * The settings of a pack in Aetherion's own format, from the {@code options} in its manifest: one page in the sidebar
 * per {@code page} named there, in the manifest's order. Apply or Done saves them and loads the pack again.
 */
final class NativeOptionPages {
    private NativeOptionPages() {
    }

    /** The settings screen of the current pack, or null if none is on or it has nothing to set. */
    @Nullable
    static Screen screen(@Nullable Screen parent) {
        NativePack pack = NativePacks.current();
        if (pack == null || pack.manifest().options().isEmpty()) {
            return null;
        }
        Map<String, String> staged = new HashMap<>();
        Map<String, List<OptionEntry<?>>> rows = new LinkedHashMap<>();
        for (PackManifest.Option option : pack.manifest().options()) {
            rows.computeIfAbsent(option.page(), page -> new ArrayList<>()).add(row(pack, option, staged));
        }
        rows.values().iterator().next().add(PackOptionPages.resetRow(() -> PackOptionPages.save(Map.of(), ShaderPackManager::setNativeOptions)));
        List<OptionPage> pages = new ArrayList<>();
        rows.forEach((page, entries) -> {
            Component title = page.isEmpty() ? Component.translatable("aetherion_core.pack_options.main") : Component.literal(page);
            pages.add(new OptionPage(title, List.of(new OptionGroup(title, entries))));
        });
        return new AetherionOptionsScreen(parent, Component.translatable("aetherion_core.pack_options.title"), pages,
                Component.translatable("aetherion_core.pack_options.header"), Component.literal(pack.name()),
                Component.translatable("aetherion_core.pack_options.hint"), () -> commit(pack, staged));
    }

    /** The pack loads again after Apply; the rows then show what it has. */
    private static NativePack live(NativePack pack) {
        NativePack current = NativePacks.current();
        return current != null && current.id().equals(pack.id()) ? current : pack;
    }

    private static OptionEntry<?> row(NativePack pack, PackManifest.Option option, Map<String, String> staged) {
        String id = "pack:" + option.name();
        Component label = Component.literal(option.label());
        String usual = pack.defaultOf(option);
        Tooltip tooltip = PackOptionPages.tooltip(option.comment(), option.toggle()
                ? (usual.equals("1") ? CommonComponents.OPTION_ON : CommonComponents.OPTION_OFF).getString() : option.labelOf(usual));
        if (option.toggle()) {
            return new OptionEntry<>(id, label, new OptionControl.Toggle(), () -> live(pack).valueOf(option).equals("1"),
                    value -> staged.put(option.name(), value ? "1" : "0"), value -> CommonComponents.EMPTY, value -> tooltip,
                    EnumSet.noneOf(OptionEntry.Flag.class));
        }
        List<String> values = option.values();
        OptionControl<String> control = option.slider() && values.size() > 1
                ? new OptionControl.Slider<>(0, () -> values.size() - 1, values::get, value -> Math.max(0, values.indexOf(value)))
                : new OptionControl.Cycle<>(() -> values);
        return new OptionEntry<>(id, label, control, () -> live(pack).valueOf(option), value -> staged.put(option.name(), value),
                value -> Component.literal(option.labelOf(value)), value -> tooltip, EnumSet.noneOf(OptionEntry.Flag.class));
    }

    private static void commit(NativePack pack, Map<String, String> staged) {
        if (staged.isEmpty()) {
            return;
        }
        NativePack live = live(pack);
        Map<String, String> values = new HashMap<>();
        for (PackManifest.Option option : live.manifest().options()) {
            values.put(option.name(), staged.getOrDefault(option.name(), live.valueOf(option)));
        }
        staged.clear();
        PackOptionPages.save(values, ShaderPackManager::setNativeOptions);
    }
}
