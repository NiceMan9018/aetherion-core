package com.NiceMan9018.AetherionCore.aetherion_core.shader.pack;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Consumer;
import javax.annotation.Nullable;

/**
 * The pack's own settings menu from {@code shaders.properties} (Phase 6.1), in the OptiFine format:
 * <ul>
 * <li>{@code screen = ...} the main screen, {@code screen.<NAME> = ...} a sub-screen. Entries: an
 * option name, {@code [NAME]} a link to a sub-screen, {@code <empty>} a gap, {@code <profile>} the
 * profile selector, {@code *} every option no screen names;</li>
 * <li>{@code sliders = ...} options shown as sliders over their value list;</li>
 * <li>{@code profile.<NAME> = ...} presets: {@code OPTION} / {@code !OPTION} (toggle on / off),
 * {@code OPTION=value} or {@code OPTION:value}, {@code profile.<OTHER>} (included first),
 * {@code program.*} entries (ignored: programs follow the options).</li>
 * </ul>
 * Without a {@code screen} key, the main screen lists every option. No GL: unit-testable.
 */
public final class PackMenu {
    /** The key of the main screen in {@link #screens()}. */
    public static final String MAIN = "";

    public sealed interface Item {
    }

    public record OptionItem(String name) implements Item {
    }

    public record Link(String screen) implements Item {
    }

    public record Empty() implements Item {
    }

    public record ProfileItem() implements Item {
    }

    private final Map<String, List<Item>> screens;
    private final Set<String> sliders;
    private final Map<String, Map<String, String>> profiles;

    private PackMenu(Map<String, List<Item>> screens, Set<String> sliders, Map<String, Map<String, String>> profiles) {
        this.screens = screens;
        this.sliders = sliders;
        this.profiles = profiles;
    }

    /** Reachable screens in menu order (the main screen first, then sub-screens as first linked), name → items. */
    public Map<String, List<Item>> screens() {
        return screens;
    }

    public boolean isSlider(String option) {
        return sliders.contains(option);
    }

    /** Profile name → option values (toggles as true/false), in declaration order. */
    public Map<String, Map<String, String>> profiles() {
        return profiles;
    }

    /** The first profile whose values all match the options' current values, or null ("Custom"). */
    @Nullable
    public String currentProfile(PackOptions options) {
        for (Map.Entry<String, Map<String, String>> profile : profiles.entrySet()) {
            if (profile.getValue().isEmpty()) {
                continue; // sets nothing (all its values were refused): would match anything
            }
            boolean all = true;
            for (Map.Entry<String, String> value : profile.getValue().entrySet()) {
                if (!value.getValue().equals(options.value(value.getKey()))) {
                    all = false;
                    break;
                }
            }
            if (all) {
                return profile.getKey();
            }
        }
        return null;
    }

    public static PackMenu parse(PackProperties properties, PackOptions options, Consumer<String> warnings) {
        Map<String, String> all = properties.all();
        Map<String, ShaderOption> known = options.all();

        // Profiles first: their values are checked against the options.
        Map<String, Map<String, String>> profiles = new LinkedHashMap<>();
        for (String key : all.keySet()) {
            if (key.startsWith("profile.")) {
                resolveProfile(key.substring("profile.".length()), all, known, profiles, new HashSet<>(), warnings);
            }
        }
        // properties.all() is sorted; keep the order the profile selector shows: the main screen's
        // <profile> has none, so use the order of declaration in the file where it is known.
        Map<String, Map<String, String>> ordered = new LinkedHashMap<>();
        for (String name : properties.order("profile.")) {
            Map<String, String> values = profiles.get(name);
            if (values != null) {
                ordered.put(name, values);
            }
        }
        profiles.forEach(ordered::putIfAbsent);

        Set<String> sliders = new LinkedHashSet<>();
        String sliderList = all.get("sliders");
        if (sliderList != null) {
            for (String name : sliderList.split("\\s+")) {
                if (!name.isEmpty()) {
                    sliders.add(name);
                }
            }
        }

        Map<String, List<String>> raw = new LinkedHashMap<>();
        for (Map.Entry<String, String> entry : all.entrySet()) {
            String key = entry.getKey();
            if (key.equals("screen")) {
                raw.put(MAIN, tokens(entry.getValue()));
            } else if (key.startsWith("screen.") && !key.endsWith(".columns")) {
                raw.put(key.substring("screen.".length()), tokens(entry.getValue()));
            }
        }
        Set<String> named = new HashSet<>();
        raw.values().forEach(list -> list.forEach(token -> {
            if (known.containsKey(token)) {
                named.add(token);
            }
        }));
        List<String> unnamed = known.keySet().stream().filter(name -> !named.contains(name)).sorted().toList();

        Map<String, List<Item>> screens = new LinkedHashMap<>();
        if (!raw.containsKey(MAIN)) {
            List<Item> items = new ArrayList<>();
            if (!ordered.isEmpty()) {
                items.add(new ProfileItem());
            }
            known.keySet().stream().sorted().forEach(name -> items.add(new OptionItem(name)));
            screens.put(MAIN, items);
        }
        addScreen(MAIN, raw, known, unnamed, screens, warnings); // screens no link reaches are not offered (as in OptiFine)
        return new PackMenu(Collections.unmodifiableMap(screens), Collections.unmodifiableSet(sliders),
                Collections.unmodifiableMap(ordered));
    }

    private static void addScreen(String name, Map<String, List<String>> raw, Map<String, ShaderOption> known,
                                  List<String> unnamed, Map<String, List<Item>> screens, Consumer<String> warnings) {
        if (screens.containsKey(name) || !raw.containsKey(name)) {
            return;
        }
        List<Item> items = new ArrayList<>();
        screens.put(name, items); // before the links: a cycle of links ends here
        List<String> links = new ArrayList<>();
        for (String token : raw.get(name)) {
            if (token.equals("<empty>")) {
                items.add(new Empty());
            } else if (token.equals("<profile>")) {
                items.add(new ProfileItem());
            } else if (token.equals("*")) {
                unnamed.forEach(option -> items.add(new OptionItem(option)));
            } else if (token.startsWith("[") && token.endsWith("]") && token.length() > 2) {
                String target = token.substring(1, token.length() - 1);
                if (raw.containsKey(target)) {
                    items.add(new Link(target));
                    links.add(target);
                } else {
                    warnings.accept("shaders.properties: screen " + (name.isEmpty() ? "(main)" : name)
                            + " links to " + target + ", which is not defined");
                }
            } else if (known.containsKey(token)) {
                items.add(new OptionItem(token));
            }
            // Other names are options this pack does not define (often behind another option); skipped.
        }
        links.forEach(target -> addScreen(target, raw, known, unnamed, screens, warnings));
    }

    private static void resolveProfile(String name, Map<String, String> all, Map<String, ShaderOption> known,
                                       Map<String, Map<String, String>> done, Set<String> visiting,
                                       Consumer<String> warnings) {
        if (done.containsKey(name)) {
            return;
        }
        String list = all.get("profile." + name);
        if (list == null || !visiting.add(name)) {
            if (list != null) {
                warnings.accept("shaders.properties: profile." + name + " includes itself");
            }
            return;
        }
        Map<String, String> values = new LinkedHashMap<>();
        for (String token : tokens(list)) {
            if (token.startsWith("profile.")) {
                String other = token.substring("profile.".length());
                resolveProfile(other, all, known, done, visiting, warnings);
                values.putAll(done.getOrDefault(other, Map.of()));
                continue;
            }
            if (token.startsWith("program.") || token.startsWith("!program.")) {
                continue;
            }
            String option;
            String value;
            int separator = indexOfSeparator(token);
            if (token.startsWith("!")) {
                option = token.substring(1);
                value = "false";
            } else if (separator > 0) {
                option = token.substring(0, separator);
                value = token.substring(separator + 1);
            } else {
                option = token;
                value = "true";
            }
            ShaderOption definition = known.get(option);
            if (definition == null) {
                continue; // an option behind a condition that is off, or one this pack no longer has
            }
            if (!definition.accepts(value)) {
                String normalized = normalizeNumber(value, definition);
                if (normalized == null) {
                    warnings.accept("shaders.properties: profile." + name + " sets " + option + " to " + value
                            + ", which it does not accept");
                    continue;
                }
                value = normalized;
            }
            values.put(option, value);
        }
        visiting.remove(name);
        done.put(name, Collections.unmodifiableMap(values));
    }

    /** "64" for an option listing "64.0", and the reverse: the value as the option writes it, or null. */
    @Nullable
    private static String normalizeNumber(String value, ShaderOption option) {
        try {
            double wanted = Double.parseDouble(value);
            for (String allowed : option.allowedValues()) {
                try {
                    if (Double.parseDouble(allowed) == wanted) {
                        return allowed;
                    }
                } catch (NumberFormatException ignored) {
                    // not a number
                }
            }
        } catch (NumberFormatException ignored) {
            // not a number
        }
        return null;
    }

    private static int indexOfSeparator(String token) {
        int equals = token.indexOf('=');
        int colon = token.indexOf(':');
        if (equals < 0) {
            return colon;
        }
        return colon < 0 ? equals : Math.min(equals, colon);
    }

    private static List<String> tokens(String value) {
        List<String> out = new ArrayList<>();
        for (String token : value.trim().split("\\s+")) {
            if (!token.isEmpty()) {
                out.add(token);
            }
        }
        return out;
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof PackMenu menu && screens.equals(menu.screens) && sliders.equals(menu.sliders)
                && profiles.equals(menu.profiles);
    }

    @Override
    public int hashCode() {
        return Objects.hash(screens, sliders, profiles);
    }
}
