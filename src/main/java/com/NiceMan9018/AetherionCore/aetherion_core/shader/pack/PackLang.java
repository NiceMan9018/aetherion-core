package com.NiceMan9018.AetherionCore.aetherion_core.shader.pack;

import java.io.IOException;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import javax.annotation.Nullable;

/**
 * The pack's own translations ({@code shaders/lang/<code>.lang}, Phase 6.1): {@code option.NAME},
 * {@code option.NAME.comment}, {@code value.NAME.VALUE}, {@code screen.NAME}, {@code screen.NAME.comment},
 * {@code profile.NAME}, {@code profile.comment}, {@code prefix.NAME}, {@code suffix.NAME}. Read as
 * plain UTF-8 {@code key=value} lines (not Java properties: packs write raw {@code §} codes and
 * backslashes). The game's language over en_US; a missing key falls back to the plain name.
 */
public final class PackLang {
    public static final PackLang EMPTY = new PackLang(Map.of());

    private final Map<String, String> entries;

    PackLang(Map<String, String> entries) {
        this.entries = entries;
    }

    /** en_US, then {@code languageCode} (e.g. "de_de") over it; file names in either case. */
    static PackLang read(ShaderPackSource source, String languageCode) throws IOException {
        Map<String, String> entries = new HashMap<>();
        readInto(source, "en_us", entries);
        if (!languageCode.equalsIgnoreCase("en_us")) {
            readInto(source, languageCode, entries);
        }
        return new PackLang(Map.copyOf(entries));
    }

    private static void readInto(ShaderPackSource source, String code, Map<String, String> into) throws IOException {
        String lower = code.toLowerCase(Locale.ROOT);
        int underscore = lower.indexOf('_');
        String mixed = underscore < 0 ? lower : lower.substring(0, underscore) + lower.substring(underscore).toUpperCase(Locale.ROOT);
        for (String name : List.of(mixed, lower, code)) {
            Optional<String> text = source.read("lang/" + name + ".lang");
            if (text.isPresent()) {
                parse(text.get(), into);
                return;
            }
        }
    }

    static void parse(String text, Map<String, String> into) {
        for (String line : text.split("\n")) {
            String trimmed = line.strip();
            if (trimmed.isEmpty() || trimmed.startsWith("#")) {
                continue;
            }
            int equals = trimmed.indexOf('=');
            if (equals > 0) {
                into.put(trimmed.substring(0, equals).strip(), trimmed.substring(equals + 1).strip());
            }
        }
    }

    @Nullable
    public String get(String key) {
        return entries.get(key);
    }

    public String option(String name) {
        return entries.getOrDefault("option." + name, name);
    }

    @Nullable
    public String optionComment(String name) {
        return entries.get("option." + name + ".comment");
    }

    /** A value as shown: {@code value.NAME.VALUE}, else prefix + value + suffix. */
    public String value(String name, String value) {
        String own = entries.get("value." + name + "." + value);
        if (own != null) {
            return own;
        }
        return entries.getOrDefault("prefix." + name, "") + value + entries.getOrDefault("suffix." + name, "");
    }

    public String screen(String name) {
        return entries.getOrDefault("screen." + name, name);
    }

    @Nullable
    public String screenComment(String name) {
        return entries.get("screen." + name + ".comment");
    }

    public String profile(String name) {
        return entries.getOrDefault("profile." + name, name);
    }

    @Nullable
    public String profileComment() {
        return entries.get("profile.comment");
    }
}
