package com.NiceMan9018.AetherionCore.aetherion_core.shader.pack;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import javax.annotation.Nullable;

/**
 * A pack's {@code block.properties}, {@code item.properties} or {@code entity.properties} after
 * preprocessing (Phase 4b.5b/c): which blocks (or states), items or entity types get which id.
 * Pure text: resolving names against the registries happens when the tables are installed
 * ({@code PackMaterials}, {@code PackIds}).
 *
 * <p>Items and entities use the same entry syntax without properties; names the registries do not
 * have ({@code current_player}, {@code entity_flame}) are looked up by the code that knows them.
 *
 * <p>Lines are {@code <kind>.<id>=<entry> <entry> ...}. An entry is {@code [namespace:]name} followed by
 * any number of {@code :property=value[,value...]}; the namespace defaults to {@code minecraft}.
 * {@code layer.<layer>=...} lines are render layer overrides.
 *
 * <p>In {@code block.*} lines, {@code %[namespace:]tag} with the same optional properties names every
 * block of a block tag (Iris's syntax, {@code IRIS_TAG_SUPPORT}).
 *
 * @param entries every entry that names a block, item or entity, by id, in file order within one id
 * @param tags    the entries that name a block tag, in file order: the first one covering a state wins
 * @param layers  {@code layer.*} key → entries
 */
public record IdMappings(List<Entry> entries, List<Entry> tags, Map<String, List<Entry>> layers) {
    public static final IdMappings EMPTY = new IdMappings(List.of(), List.of(), Map.of());

    /**
     * One entry: a block (or block tag), and per listed property the accepted values (empty = every state).
     */
    public record Entry(int id, String namespace, String path, Map<String, Set<String>> properties) {
        public String blockId() {
            return namespace + ":" + path;
        }
    }

    public boolean isEmpty() {
        return entries.isEmpty() && tags.isEmpty();
    }

    /** Parses a preprocessed {@code block.properties}'s key/value pairs (from {@link PackProperties#inFileOrder()}). */
    public static IdMappings parse(Map<String, String> values, Consumer<String> warnings) {
        return parse(values, "block", warnings);
    }

    /** @param kind {@code block}, {@code item} or {@code entity}: the key prefix and file name */
    public static IdMappings parse(Map<String, String> values, String kind, Consumer<String> warnings) {
        String prefix = kind + ".";
        String file = kind + ".properties";
        List<Entry> entries = new ArrayList<>();
        List<Entry> tags = new ArrayList<>();
        Map<String, List<Entry>> layers = new LinkedHashMap<>();
        List<Map.Entry<Integer, String>> ids = new ArrayList<>();
        for (Map.Entry<String, String> line : values.entrySet()) {
            String key = line.getKey();
            if (key.startsWith(prefix)) {
                try {
                    ids.add(Map.entry(Integer.parseInt(key.substring(prefix.length()).strip()), line.getValue()));
                } catch (NumberFormatException e) {
                    warnings.accept(file + ": " + key + " is not a numeric id");
                }
            } else if (kind.equals("block") && key.startsWith("layer.")) {
                List<Entry> layer = new ArrayList<>();
                parseEntries(-1, line.getValue(), layer, null, file, warnings);
                layers.put(key.substring("layer.".length()), List.copyOf(layer));
            }
        }
        for (Map.Entry<Integer, String> id : ids) {
            if (id.getKey() < 0 || id.getKey() > 65534) {
                warnings.accept(file + ": " + prefix + id.getKey() + " is outside 0..65534; ignored");
                continue;
            }
            parseEntries(id.getKey(), id.getValue(), entries, kind.equals("block") ? tags : null, file, warnings);
        }
        entries.sort(Comparator.comparingInt(Entry::id)); // stable: file order within one id
        return new IdMappings(List.copyOf(entries), List.copyOf(tags), Collections.unmodifiableMap(layers));
    }

    /** @param tags where {@code %tag} entries go, or null where tags are not allowed */
    private static void parseEntries(int id, String text, List<Entry> out, @Nullable List<Entry> tags, String file,
                                     Consumer<String> warnings) {
        for (String token : text.split("\\s+")) {
            if (token.isEmpty()) {
                continue;
            }
            boolean tag = token.startsWith("%");
            if (tag && tags == null) {
                warnings.accept(file + ": '" + token + "' ignored, tags work only in block.<id> lines");
                continue;
            }
            Entry entry = parseEntry(id, tag ? token.replace("%", "") : token);
            if (entry == null) {
                warnings.accept(file + ": cannot read entry '" + token + "'");
            } else {
                (tag ? tags : out).add(entry);
            }
        }
    }

    /** {@code [namespace:]name(:property=value[,value])*}, or null when malformed. */
    static Entry parseEntry(int id, String token) {
        String[] parts = token.split(":");
        int firstProperty = parts.length;
        for (int i = 0; i < parts.length; i++) {
            if (parts[i].contains("=")) {
                firstProperty = i;
                break;
            }
        }
        String namespace;
        String path;
        if (firstProperty == 1) {
            namespace = "minecraft";
            path = parts[0];
        } else if (firstProperty == 2) {
            namespace = parts[0];
            path = parts[1];
        } else {
            return null;
        }
        if (namespace.isEmpty() || path.isEmpty()) {
            return null;
        }
        Map<String, Set<String>> properties = new LinkedHashMap<>();
        for (int i = firstProperty; i < parts.length; i++) {
            int equals = parts[i].indexOf('=');
            if (equals <= 0) {
                return null;
            }
            Set<String> accepted = new LinkedHashSet<>();
            for (String value : parts[i].substring(equals + 1).split(",")) {
                if (!value.isEmpty()) {
                    accepted.add(value);
                }
            }
            properties.computeIfAbsent(parts[i].substring(0, equals), k -> new LinkedHashSet<>()).addAll(accepted);
        }
        return new Entry(id, namespace, path, Collections.unmodifiableMap(properties));
    }
}
