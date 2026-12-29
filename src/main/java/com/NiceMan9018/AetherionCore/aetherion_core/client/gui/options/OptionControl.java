package com.NiceMan9018.AetherionCore.aetherion_core.client.gui.options;

import net.minecraft.network.chat.Component;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.function.IntFunction;
import java.util.function.IntSupplier;
import java.util.function.Supplier;
import java.util.function.ToIntFunction;

/** How an option is edited in the settings screen. */
public sealed interface OptionControl<T> {

    /** A checkbox. Only valid for {@code Boolean} options. */
    record Toggle() implements OptionControl<Boolean> {
    }

    /**
     * One choice of several: choosing a row makes it pending-true and every other row of the same
     * {@code group} pending-false. Only valid for {@code Boolean} options; the setter acts on true.
     */
    record Radio(String group) implements OptionControl<Boolean> {
    }

    /** A row that opens page {@code page} of the screen (a pack's sub-screen, or Back). */
    record Link(int page) implements OptionControl<Boolean> {
    }

    /** A row that runs {@code action} when clicked, at once (not pending). Shows {@code label} on the right. */
    record Action(Component label, Runnable action) implements OptionControl<Boolean> {
    }

    /**
     * 8.1: a button that opens a list of {@code values}; picking one makes it pending. {@code choiceId}
     * names each value for search and the self-test (the shader pack list keeps its 6.x row ids).
     */
    record Dropdown<T>(Supplier<List<T>> values, Function<T, String> choiceId) implements OptionControl<T> {
    }

    /**
     * 8.1: a button that fills in pending values for other options (by id), like a player choosing
     * them one by one: shown as pending, reverted by Undo, written by Apply.
     */
    record Preset(Component label, Supplier<Map<String, Object>> values) implements OptionControl<Boolean> {
    }

    /** Click to step through a list of values; right-click or Shift-click steps backwards. */
    record Cycle<T>(Supplier<List<T>> values) implements OptionControl<T> {
        public T step(T current, boolean reverse) {
            List<T> list = values.get();
            if (list.isEmpty()) {
                return current;
            }
            int index = -1;
            for (int i = 0; i < list.size(); i++) {
                if (Objects.equals(list.get(i), current)) {
                    index = i;
                    break;
                }
            }
            if (index < 0) {
                return list.get(0);
            }
            int next = Math.floorMod(index + (reverse ? -1 : 1), list.size());
            return list.get(next);
        }
    }

    /**
     * A slider over the integer positions {@code min..max()}. Positions map to option values through
     * {@code fromPosition}/{@code toPosition}, mirroring how vanilla maps its own sliders.
     */
    record Slider<T>(int min, IntSupplier maxSupplier, IntFunction<T> fromPosition, ToIntFunction<T> toPosition)
            implements OptionControl<T> {
        public int max() {
            return Math.max(min, maxSupplier.getAsInt());
        }

        public int position(T value) {
            return Math.clamp(toPosition.applyAsInt(value), min, max());
        }

        public T valueAt(int position) {
            return fromPosition.apply(Math.clamp(position, min, max()));
        }

        public float fraction(T value) {
            int range = max() - min;
            return range == 0 ? 0.0F : (position(value) - min) / (float) range;
        }

        public T valueAtFraction(double fraction) {
            int range = max() - min;
            return valueAt(min + (int) Math.round(Math.clamp(fraction, 0.0, 1.0) * range));
        }
    }
}
