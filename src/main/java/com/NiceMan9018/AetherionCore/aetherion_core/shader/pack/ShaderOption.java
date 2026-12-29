package com.NiceMan9018.AetherionCore.aetherion_core.shader.pack;

import java.util.List;

/**
 * A user-settable pack option, found in the pack's GLSL sources:
 * <ul>
 *   <li>{@link Kind#TOGGLE}: {@code #define NAME} (on) or {@code //#define NAME} (off), used by an
 *       {@code #ifdef}/{@code #ifndef}/{@code defined} somewhere in the pack;</li>
 *   <li>{@link Kind#DEFINE}: {@code #define NAME value // [a b c]};</li>
 *   <li>{@link Kind#CONST}: {@code const int|float NAME = value; // [a b c]}.</li>
 * </ul>
 *
 * @param file          where it is defined (first definition wins)
 * @param allowedValues the bracketed list (empty for toggles), default value included
 * @param comment       the text of the trailing comment without the value list, for tooltips
 */
public record ShaderOption(String name, Kind kind, String defaultValue, List<String> allowedValues, String file,
                           String comment) {
    public enum Kind { TOGGLE, DEFINE, CONST }

    public boolean isToggle() {
        return kind == Kind.TOGGLE;
    }

    /** Whether {@code value} is acceptable for this option. */
    public boolean accepts(String value) {
        if (kind == Kind.TOGGLE) {
            return value.equals("true") || value.equals("false");
        }
        return allowedValues.contains(value);
    }
}
