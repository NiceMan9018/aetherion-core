package com.NiceMan9018.AetherionCore.aetherion_core.client.gui.options;

import com.NiceMan9018.AetherionCore.aetherion_core.mixin.accessor.OptionInstanceAccessor;
import java.util.EnumSet;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;
import javax.annotation.Nullable;
import net.minecraft.client.OptionInstance;
import net.minecraft.client.Options;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.resources.language.I18n;
import net.minecraft.network.chat.Component;

/**
 * One row in the settings screen. Edits are held as a pending value until {@link #apply()} so the
 * screen can offer Apply / Undo, instead of vanilla's apply-on-click.
 */
public final class OptionEntry<T> {

    /** Side effects the screen runs once after a batch of changes is applied. */
    public enum Flag {
        RELOAD_TEXTURES,
        APPLY_VIDEO_MODE,
        /** 8.1: Apply rebuilds every chunk once, however many such options changed. */
        REBUILD_CHUNKS,
        /** 8.1: Apply reloads the current shader pack once (unless a pack is being chosen anyway). */
        RELOAD_PACK,
        /** 8.1: the setter itself loads or turns off a pack (the pack choice). */
        LOADS_PACK
    }

    private final String id;
    private final Component name;
    private final OptionControl<T> control;
    private final Supplier<T> getter;
    private final Consumer<T> setter;
    private final Function<T, Component> formatter;
    private final Function<T, Tooltip> tooltip;
    private final Set<Flag> flags;

    private T pending;
    private boolean dirty;

    private T lastFormattedValue;
    private Component lastFormatted;

    public OptionEntry(String id, Component name, OptionControl<T> control, Supplier<T> getter, Consumer<T> setter,
                       Function<T, Component> formatter, Function<T, Tooltip> tooltip, Set<Flag> flags) {
        this.id = id;
        this.name = name;
        this.control = control;
        this.getter = getter;
        this.setter = setter;
        this.formatter = formatter;
        this.tooltip = tooltip;
        this.flags = flags.isEmpty() ? EnumSet.noneOf(Flag.class) : EnumSet.copyOf(flags);
    }

    /** Wraps a vanilla option, reusing its caption, value labels, tooltips and change callback. */
    public static <T> OptionEntry<T> vanilla(String id, OptionInstance<T> option, OptionControl<T> control, Flag... flags) {
        return vanilla(id, option, control, option::set, flags);
    }

    /** As {@link #vanilla(String, OptionInstance, OptionControl, Flag...)} with a custom setter. */
    public static <T> OptionEntry<T> vanilla(String id, OptionInstance<T> option, OptionControl<T> control,
                                             Consumer<T> setter, Flag... flags) {
        Component caption = option.caption;
        Function<T, Component> format = value -> valueOnly(caption, option.toString.apply(value));
        @SuppressWarnings("unchecked")
        OptionInstance.TooltipSupplier<T> vanillaTooltip =
                (OptionInstance.TooltipSupplier<T>) ((OptionInstanceAccessor) (Object) option).aetherion$getTooltip();
        Tooltip fallback = langTooltip(id);
        Function<T, Tooltip> tooltip = value -> {
            Tooltip own = vanillaTooltip.apply(value);
            return own != null ? own : fallback;
        };
        Set<Flag> set = flags.length == 0 ? EnumSet.noneOf(Flag.class) : EnumSet.of(flags[0], flags);
        return new OptionEntry<>(id, caption, control, option::get, setter, format, tooltip, set);
    }

    /** Tooltip from {@code aetherion_core.option.<id>.tooltip}, or null if the key is missing. */
    @Nullable
    public static Tooltip langTooltip(String id) {
        String key = "aetherion_core.option." + id + ".tooltip";
        return I18n.exists(key) ? Tooltip.create(Component.translatable(key)) : null;
    }

    /**
     * Vanilla labels read "Caption: Value". The screen shows the caption on the left already, so strip it.
     * The prefix and suffix are taken from the active language's own template, so this works in any locale.
     */
    static Component valueOnly(Component caption, Component full) {
        String template = Options.genericValueLabel(caption, Component.literal("\u0001")).getString();
        int marker = template.indexOf('\u0001');
        String text = full.getString();
        if (marker >= 0) {
            String prefix = template.substring(0, marker);
            String suffix = template.substring(marker + 1);
            if (text.length() >= prefix.length() + suffix.length() && text.startsWith(prefix) && text.endsWith(suffix)) {
                return Component.literal(text.substring(prefix.length(), text.length() - suffix.length()))
                        .withStyle(full.getStyle());
            }
        }
        return full;
    }

    public String id() {
        return id;
    }

    public Component name() {
        return name;
    }

    public OptionControl<T> control() {
        return control;
    }

    public Set<Flag> flags() {
        return flags;
    }

    /** The value shown in the screen: the pending edit if there is one, otherwise the live value. */
    public T value() {
        return dirty ? pending : getter.get();
    }

    public void setPending(T value) {
        if (Objects.equals(value, getter.get())) {
            pending = null;
            dirty = false;
        } else {
            pending = value;
            dirty = true;
        }
    }

    public boolean isDirty() {
        return dirty;
    }

    /** The live value (what Apply would compare against). */
    public T liveValue() {
        return getter.get();
    }

    /**
     * 8.1 presets: sets a pending value given as Object; ignored when its type does not match the live
     * value's (a preset written for another option type). Returns whether it was taken.
     */
    @SuppressWarnings("unchecked")
    public boolean setPendingObject(Object value) {
        T live = getter.get();
        if (value == null || live != null && !live.getClass().isInstance(value)) {
            return false;
        }
        setPending((T) value);
        return true;
    }

    /** The text the description pane shows: the tooltip's message, or null. */
    @Nullable
    public Component description() {
        Tooltip shown = tooltip();
        return shown == null ? null
                : ((com.NiceMan9018.AetherionCore.aetherion_core.mixin.accessor.TooltipAccessor) shown).aetherion$getMessage();
    }

    /** 8.1: {@code aetherion_core.option.<id>.cost} ("GPU: high · CPU: low"), or null. */
    @Nullable
    public Component cost() {
        String key = "aetherion_core.option." + id + ".cost";
        return I18n.exists(key) ? Component.translatable(key) : null;
    }

    /** After the screen rebuilt its rows (6.2): keeps the old row's pending edit if it had one. */
    @SuppressWarnings("unchecked")
    public void carryPendingFrom(OptionEntry<?> old) {
        if (old.dirty && old.control.getClass() == control.getClass()) {
            setPending((T) old.pending);
        }
    }

    public void reset() {
        pending = null;
        dirty = false;
    }

    /** Writes the pending value through to the real option. Returns true if anything changed. */
    public boolean apply() {
        if (!dirty) {
            return false;
        }
        T value = pending;
        reset();
        setter.accept(value);
        return true;
    }

    public Component formattedValue() {
        T value = value();
        if (lastFormatted == null || !Objects.equals(value, lastFormattedValue)) {
            lastFormattedValue = value;
            lastFormatted = formatter.apply(value);
        }
        return lastFormatted;
    }

    @Nullable
    public Tooltip tooltip() {
        return tooltip.apply(value());
    }

    public boolean matches(String lowerCaseQuery) {
        if (name.getString().toLowerCase(Locale.ROOT).contains(lowerCaseQuery)) {
            return true;
        }
        if (control instanceof OptionControl.Dropdown<?> dropdown) {
            // 8.1: the shader pack list is one row now; a search for a pack's name still finds it.
            for (Object value : dropdown.values().get()) {
                if (formatAny(value).getString().toLowerCase(Locale.ROOT).contains(lowerCaseQuery)) {
                    return true;
                }
            }
        }
        return false;
    }

    /** How {@code value} (one of a dropdown's values) is shown. */
    @SuppressWarnings("unchecked")
    public Component formatAny(Object value) {
        return formatter.apply((T) value);
    }
}
