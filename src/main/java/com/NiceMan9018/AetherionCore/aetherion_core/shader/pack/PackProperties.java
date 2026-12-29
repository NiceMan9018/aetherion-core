package com.NiceMan9018.AetherionCore.aetherion_core.shader.pack;

import java.io.IOException;
import java.io.StringReader;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.LinkedHashSet;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;
import java.util.TreeMap;
import java.util.function.Consumer;
import javax.annotation.Nullable;

/**
 * {@code shaders.properties} after preprocessing with the standard and option macros. Values are
 * kept as text; typed getters cover what the loader needs now, the rest is read by later stages
 * through {@link #get}.
 */
public final class PackProperties {
    private final Map<String, String> values;
    /** Keys in the order the file declares them (first declaration). */
    private final List<String> order;

    private PackProperties(Map<String, String> values, List<String> order) {
        this.values = values;
        this.order = order;
    }

    public static PackProperties empty() {
        return new PackProperties(Map.of(), List.of());
    }

    /**
     * Keys Iris reads without macro replacement, so option names in them stay names: the option
     * screens, sliders, profiles and the feature lists.
     */
    private static final List<String> UNEXPANDED_PREFIXES =
            List.of("screen", "sliders", "profile.", "iris.features.");

    /**
     * {@code shaders.properties}, read as Iris reads it: object-like macros are replaced in the
     * values (and keys), except for {@link #UNEXPANDED_PREFIXES}; options and defines given without
     * a value count as {@code 1}.
     *
     * @param text   the raw file
     * @param macros standard defines plus option macros
     */
    public static PackProperties parse(String text, Map<String, String> macros, Consumer<String> warnings) {
        Map<String, String> initial = new LinkedHashMap<>();
        macros.forEach((name, value) -> initial.put(name, value != null && value.isEmpty() ? "1" : value));
        String file = "shaders.properties";
        String expanded = new GlslPreprocessor(initial, w -> warnings.accept(file + " " + w)).expandingText().process(text);
        String plain = new GlslPreprocessor(initial, w -> { }).process(text);
        PackProperties all = load(expanded, warnings, file);
        PackProperties raw = load(plain, w -> { }, file);
        if (all == null || raw == null) {
            return empty();
        }
        Map<String, String> values = new TreeMap<>();
        all.values.forEach((key, value) -> {
            if (!unexpanded(key)) {
                values.put(key, value);
            }
        });
        raw.values.forEach((key, value) -> {
            if (unexpanded(key)) {
                values.put(key, value);
            }
        });
        List<String> order = new ArrayList<>();
        for (String key : all.order) {
            if (!unexpanded(key)) {
                order.add(key);
            }
        }
        for (String key : raw.order) {
            if (unexpanded(key)) {
                order.add(key);
            }
        }
        return new PackProperties(Collections.unmodifiableMap(values), List.copyOf(new LinkedHashSet<>(order)));
    }

    private static boolean unexpanded(String key) {
        for (String prefix : UNEXPANDED_PREFIXES) {
            if (key.startsWith(prefix)) {
                return true;
            }
        }
        return false;
    }

    /** Another properties file of the pack ({@code block.properties}, ...): conditions only. */
    public static PackProperties parse(String text, Map<String, String> macros, Consumer<String> warnings, String file) {
        GlslPreprocessor preprocessor = new GlslPreprocessor(macros, w -> warnings.accept(file + " " + w));
        PackProperties loaded = load(preprocessor.process(text), warnings, file);
        return loaded == null ? empty() : loaded;
    }

    @Nullable
    private static PackProperties load(String processed, Consumer<String> warnings, String file) {
        List<String> order = new ArrayList<>();
        Properties properties = new Properties() {
            @Override
            public synchronized Object put(Object key, Object value) {
                String name = key.toString().strip();
                if (!containsKey(key)) {
                    order.add(name);
                }
                return super.put(key, value);
            }
        };
        try {
            properties.load(new StringReader(processed));
        } catch (IOException | IllegalArgumentException e) {
            warnings.accept(file + " could not be read: " + e.getMessage());
            return null;
        }
        Map<String, String> values = new TreeMap<>();
        for (String key : properties.stringPropertyNames()) {
            values.put(key.strip(), properties.getProperty(key).strip());
        }
        return new PackProperties(Collections.unmodifiableMap(values), List.copyOf(new LinkedHashSet<>(order)));
    }

    @Nullable
    public String get(String key) {
        return values.get(key);
    }

    public Map<String, String> all() {
        return values;
    }

    /** {@link #all()}, iterating in the order the file declares the keys. */
    public Map<String, String> inFileOrder() {
        Map<String, String> out = new LinkedHashMap<>();
        for (String key : order) {
            String value = values.get(key);
            if (value != null) {
                out.put(key, value);
            }
        }
        return out;
    }

    /** Names after {@code prefix} of the keys starting with it, in file order. */
    public List<String> order(String prefix) {
        return order.stream().filter(key -> key.startsWith(prefix)).map(key -> key.substring(prefix.length())).toList();
    }

    public boolean getBoolean(String key, boolean fallback) {
        String value = values.get(key);
        if (value == null) {
            return fallback;
        }
        return switch (value) {
            case "true", "on" -> true;
            case "false", "off" -> false;
            default -> fallback;
        };
    }

    /**
     * Whether a program is switched on. {@code program.<folder>/<name>.enabled} wins over
     * {@code program.<name>.enabled}; the value is an expression over option names
     * ({@code SHADOWS && !LOW_QUALITY}). Missing means enabled.
     *
     * @param folder the dimension folder ("" for the root)
     */
    public boolean isProgramEnabled(String folder, String program, PackOptions options, Consumer<String> warnings) {
        String expression = folder.isEmpty() ? null : values.get("program." + folder + "/" + program + ".enabled");
        if (expression == null) {
            expression = values.get("program." + program + ".enabled");
        }
        if (expression == null) {
            return true;
        }
        Map<String, String> macros = options.macros();
        try {
            return PackExpression.isTrue(expression, PackExpression.ofMacros(macros::get));
        } catch (PackExpression.ParseException e) {
            warnings.accept("program." + program + ".enabled='" + expression + "' cannot be evaluated ("
                    + e.getMessage() + "); program left enabled");
            return true;
        }
    }
}
