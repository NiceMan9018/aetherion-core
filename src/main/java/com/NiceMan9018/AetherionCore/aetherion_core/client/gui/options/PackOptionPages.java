package com.NiceMan9018.AetherionCore.aetherion_core.client.gui.options;

import com.NiceMan9018.AetherionCore.aetherion_core.shader.ShaderPackManager;
import com.NiceMan9018.AetherionCore.aetherion_core.shader.pack.PackLang;
import com.NiceMan9018.AetherionCore.aetherion_core.shader.pack.PackMenu;
import com.NiceMan9018.AetherionCore.aetherion_core.shader.pack.PackOptions;
import com.NiceMan9018.AetherionCore.aetherion_core.shader.pack.ShaderOption;
import com.NiceMan9018.AetherionCore.aetherion_core.shader.pack.ShaderPack;
import com.mojang.logging.LogUtils;
import java.io.IOException;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;
import javax.annotation.Nullable;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.components.toasts.SystemToast;
import net.minecraft.client.gui.screens.ConfirmScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import org.slf4j.Logger;

/**
 * Phase 6.1: the current shader pack's own settings, in the same screen as Video Settings. One page
 * per screen of the pack's menu ({@link PackMenu}): the main screen and the screens it links to in
 * the sidebar, deeper screens through link rows with a Back row. Option rows edit a pending value;
 * Apply or Done saves {@code shaderpacks/<pack>.txt} and reloads the pack (a profile first, then
 * the single options changed on top of it).
 */
public final class PackOptionPages {
    private static final Logger LOGGER = LogUtils.getLogger();
    /** The profile cycle's value when no profile matches. */
    private static final String CUSTOM = "";

    private final ShaderPack pack;
    private final PackLang lang;
    private final PackMenu menu;
    /** Values to write on Apply, on top of the profile (if one is staged). */
    private final Map<String, String> staged = new LinkedHashMap<>();
    @Nullable
    private String stagedProfile;
    /** One row per option, shared by every screen that lists it, so a pending edit shows everywhere. */
    private final Map<String, OptionEntry<?>> rows = new HashMap<>();
    private OptionEntry<String> profileRow;

    private PackOptionPages(ShaderPack pack) {
        this.pack = pack;
        this.lang = pack.lang();
        this.menu = pack.menu();
    }

    /** The settings screen of the current pack, or null if no pack is on. */
    @Nullable
    public static Screen screen(@Nullable Screen parent) {
        ShaderPack pack = ShaderPackManager.current();
        if (pack == null) {
            return NativeOptionPages.screen(parent);
        }
        PackOptionPages builder = new PackOptionPages(pack);
        List<OptionPage> pages = builder.pages();
        String shown = pack.name().toLowerCase(java.util.Locale.ROOT).endsWith(".zip")
                ? pack.name().substring(0, pack.name().length() - 4) : pack.name();
        return new AetherionOptionsScreen(parent, Component.translatable("aetherion_core.pack_options.title"), pages,
                Component.translatable("aetherion_core.pack_options.header"), Component.literal(shown),
                Component.translatable("aetherion_core.pack_options.hint"), builder::commit);
    }

    // ------------------------------------------------------------------ pages

    private List<OptionPage> pages() {
        List<String> names = new ArrayList<>(menu.screens().keySet());
        Map<String, Integer> index = new HashMap<>();
        for (int i = 0; i < names.size(); i++) {
            index.put(names.get(i), i);
        }
        // Parent of a screen: the first screen that links to it. The main screen and its direct
        // links are listed in the sidebar.
        Map<String, String> parentOf = new HashMap<>();
        for (String name : names) {
            for (PackMenu.Item item : menu.screens().get(name)) {
                if (item instanceof PackMenu.Link link) {
                    parentOf.putIfAbsent(link.screen(), name);
                }
            }
        }
        List<OptionPage> pages = new ArrayList<>();
        for (String name : names) {
            String parent = parentOf.get(name);
            boolean inSidebar = name.equals(PackMenu.MAIN) || PackMenu.MAIN.equals(parent);
            List<OptionEntry<?>> entries = new ArrayList<>();
            if (!inSidebar && parent != null) {
                entries.add(new OptionEntry<>("back:" + name, Component.translatable("aetherion_core.pack_options.back",
                        Component.literal(screenTitle(parent))), new OptionControl.Link(index.get(parent)), () -> false,
                        value -> {
                        }, value -> CommonComponents.EMPTY, value -> null, EnumSet.noneOf(OptionEntry.Flag.class)));
            }
            for (PackMenu.Item item : menu.screens().get(name)) {
                OptionEntry<?> entry = switch (item) {
                    case PackMenu.OptionItem option -> optionRow(option.name());
                    case PackMenu.Link link -> linkRow(link.screen(), index.get(link.screen()));
                    case PackMenu.ProfileItem profile -> profileRow();
                    case PackMenu.Empty empty -> null;
                };
                if (entry != null) {
                    entries.add(entry);
                }
            }
            if (name.equals(PackMenu.MAIN)) {
                entries.add(resetRow());
            }
            String title = screenTitle(name);
            pages.add(new OptionPage(Component.literal(title),
                    List.of(new OptionGroup(Component.literal(title), entries)),
                    inSidebar ? -1 : index.getOrDefault(parent, 0)));
        }
        return pages;
    }

    private String screenTitle(String name) {
        return name.equals(PackMenu.MAIN) ? Component.translatable("aetherion_core.pack_options.main").getString() : lang.screen(name);
    }

    /** The live pack's values (the pack reloads after Apply; rows follow it). */
    private PackOptions live() {
        ShaderPack current = ShaderPackManager.current();
        return current != null && current.name().equals(pack.name()) ? current.options() : pack.options();
    }

    @Nullable
    private OptionEntry<?> optionRow(String name) {
        OptionEntry<?> existing = rows.get(name);
        if (existing != null) {
            return existing;
        }
        ShaderOption option = pack.options().get(name);
        if (option == null) {
            return null;
        }
        Component label = Component.literal(lang.option(name));
        Tooltip tooltip = tooltip(lang.optionComment(name), option.isToggle()
                ? (option.defaultValue().equals("true") ? CommonComponents.OPTION_ON : CommonComponents.OPTION_OFF).getString()
                : lang.value(name, option.defaultValue()));
        OptionEntry<?> entry;
        if (option.isToggle()) {
            entry = new OptionEntry<>("pack:" + name, label, new OptionControl.Toggle(), () -> live().isOn(name),
                    value -> staged.put(name, String.valueOf(value)), value -> CommonComponents.EMPTY, value -> tooltip,
                    EnumSet.noneOf(OptionEntry.Flag.class));
        } else {
            List<String> values = option.allowedValues();
            Supplier<String> getter = () -> live().value(name);
            OptionControl<String> control = menu.isSlider(name) && values.size() > 1
                    ? new OptionControl.Slider<>(0, () -> values.size() - 1, values::get, value -> Math.max(0, values.indexOf(value)))
                    : new OptionControl.Cycle<>(() -> values);
            entry = new OptionEntry<>("pack:" + name, label, control, getter, value -> staged.put(name, value),
                    value -> Component.literal(lang.value(name, value)), value -> tooltip, EnumSet.noneOf(OptionEntry.Flag.class));
        }
        rows.put(name, entry);
        return entry;
    }

    private OptionEntry<Boolean> linkRow(String screen, int page) {
        Tooltip tooltip = tooltip(lang.screenComment(screen), null);
        return new OptionEntry<>("screen:" + screen, Component.literal(lang.screen(screen)), new OptionControl.Link(page),
                () -> false, value -> {
                }, value -> CommonComponents.EMPTY, value -> tooltip, EnumSet.noneOf(OptionEntry.Flag.class));
    }

    @Nullable
    private OptionEntry<String> profileRow() {
        if (menu.profiles().isEmpty()) {
            return null;
        }
        if (profileRow == null) {
            List<String> names = new ArrayList<>(menu.profiles().keySet());
            Tooltip tooltip = tooltip(lang.profileComment(), null);
            profileRow = new OptionEntry<>("pack:<profile>", Component.translatable("aetherion_core.pack_options.profile"),
                    new OptionControl.Cycle<>(() -> names),
                    () -> {
                        String current = menu.currentProfile(live());
                        return current != null ? current : CUSTOM;
                    },
                    value -> stagedProfile = value.equals(CUSTOM) ? null : value,
                    value -> value.equals(CUSTOM) ? Component.translatable("aetherion_core.pack_options.custom")
                            : Component.literal(lang.profile(value)),
                    value -> tooltip, EnumSet.noneOf(OptionEntry.Flag.class));
        }
        return profileRow;
    }

    private OptionEntry<Boolean> resetRow() {
        return resetRow(() -> save(Map.of()));
    }

    static OptionEntry<Boolean> resetRow(Runnable clear) {
        OptionControl.Action reset = new OptionControl.Action(Component.translatable("aetherion_core.pack_options.reset.action"), () -> {
            Minecraft minecraft = Minecraft.getInstance();
            Screen settings = minecraft.screen;
            minecraft.setScreen(new ConfirmScreen(confirmed -> {
                if (confirmed) {
                    clear.run();
                }
                minecraft.setScreen(settings);
            }, Component.translatable("aetherion_core.pack_options.reset.title"),
                    Component.translatable("aetherion_core.pack_options.reset.message")));
        });
        return new OptionEntry<>("pack:<reset>", Component.translatable("aetherion_core.pack_options.reset"), reset,
                () -> false, value -> {
                }, value -> CommonComponents.EMPTY, value -> null, EnumSet.noneOf(OptionEntry.Flag.class));
    }

    @Nullable
    static Tooltip tooltip(@Nullable String comment, @Nullable String defaultValue) {
        String text = comment == null ? "" : comment;
        if (defaultValue != null) {
            text = (text.isEmpty() ? "" : text + "\n\n")
                    + Component.translatable("aetherion_core.pack_options.default", defaultValue).getString();
        }
        return text.isEmpty() ? null : Tooltip.create(Component.literal(text));
    }

    // ------------------------------------------------------------------ apply

    /** After Apply/Done: the current values, then the staged profile, then the staged options; save and reload. */
    private void commit() {
        if (stagedProfile == null && staged.isEmpty()) {
            return;
        }
        PackOptions live = live();
        Map<String, String> values = new LinkedHashMap<>();
        for (String name : live.all().keySet()) {
            values.put(name, live.value(name));
        }
        if (stagedProfile != null) {
            values.putAll(menu.profiles().getOrDefault(stagedProfile, Map.of()));
        }
        values.putAll(staged);
        stagedProfile = null;
        staged.clear();
        save(values);
    }

    private void save(Map<String, String> values) {
        save(values, ShaderPackManager::setOptions);
    }

    /** Writes the values down and loads the pack again. */
    interface Saver {
        void save(Map<String, String> values, java.util.function.Consumer<String> report) throws IOException;
    }

    static void save(Map<String, String> values, Saver saver) {
        Minecraft minecraft = Minecraft.getInstance();
        try {
            saver.save(values, message -> SystemToast.addOrUpdate(minecraft.getToasts(),
                    SystemToast.SystemToastId.PERIODIC_NOTIFICATION, Component.translatable("aetherion_core.pack_options.header"),
                    Component.literal(message)));
        } catch (IOException e) {
            LOGGER.warn("Could not save shader pack options", e);
            SystemToast.addOrUpdate(minecraft.getToasts(), SystemToast.SystemToastId.PERIODIC_NOTIFICATION,
                    Component.translatable("aetherion_core.pack_options.header"), Component.literal(e.getMessage()));
        }
    }
}
