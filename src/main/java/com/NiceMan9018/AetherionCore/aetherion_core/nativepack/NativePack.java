package com.NiceMan9018.AetherionCore.aetherion_core.nativepack;

import com.NiceMan9018.AetherionCore.aetherion_core.shader.pack.IdMappings;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * A loaded pack in Aetherion's own format, in one of its modes. Immutable; loading needs neither OpenGL nor the
 * render thread.
 *
 * @param id      how the pack list and the configuration name it: {@code <file>#<mode>}
 * @param shadows the shadow maps as the player has chosen them
 * @param defines what every shader sees: the mode, the options and the materials
 */
public record NativePack(String id, String name, PackManifest manifest, PackManifest.Mode mode, PackManifest.Shadows shadows,
                         PackFiles files, Map<String, String> defines, List<String> warnings) {
    /** Between the file's name and the mode; not allowed in the names of modes, and rare in those of files. */
    private static final char SEPARATOR = '#';

    public static boolean isPack(Path path) {
        return PackFiles.isPack(path);
    }

    /** The file of a pack id: what comes before the mode. */
    public static String fileOf(String id) {
        int at = id.lastIndexOf(SEPARATOR);
        return at < 0 ? id : id.substring(0, at);
    }

    /** One id per mode of the pack; only the file's name when its manifest cannot be read (choosing it tells why). */
    public static List<String> idsOf(Path path) {
        String file = path.getFileName().toString();
        try {
            List<String> ids = new ArrayList<>();
            for (PackManifest.Mode mode : PackManifest.parse(PackFiles.readManifest(path), w -> { }).modes()) {
                ids.add(file + SEPARATOR + mode.id());
            }
            return ids;
        } catch (IOException | RuntimeException e) {
            return List.of(file);
        }
    }

    /** What the player sees for an id: the mode's name. */
    public static String displayName(Path path, String id) {
        try {
            return mode(PackManifest.parse(PackFiles.readManifest(path), w -> { }), id).name();
        } catch (IOException | RuntimeException e) {
            return id;
        }
    }

    public static NativePack load(Path path, String id, Map<String, String> chosen) throws IOException {
        return load(PackFiles.read(path), id, chosen);
    }

    static NativePack load(PackFiles files, String id, Map<String, String> chosen) throws IOException {
        List<String> warnings = new ArrayList<>();
        PackManifest manifest;
        PackManifest.Mode mode;
        try {
            manifest = PackManifest.parse(files.text(PackFiles.MANIFEST), warnings::add);
            mode = mode(manifest, id);
        } catch (IllegalArgumentException e) {
            throw new IOException(e.getMessage(), e);
        }
        Map<String, String> defines = new LinkedHashMap<>();
        for (PackManifest.Mode other : manifest.modes()) {
            defines.put("MODE_" + other.id().toUpperCase(java.util.Locale.ROOT), other == mode ? "1" : "0");
        }
        for (PackManifest.Option option : manifest.options()) {
            String value = chosen.get(option.name());
            if (value != null && !option.values().contains(value)) {
                warnings.add("option " + option.name() + " has no value " + value);
                value = null;
            }
            defines.put(option.name(), value != null ? value : defaultOf(option, mode));
        }
        mode.defines().forEach(defines::putIfAbsent);
        int next = 1;
        for (String material : manifest.materials().keySet()) {
            defines.put("MATERIAL_" + material.toUpperCase(java.util.Locale.ROOT), next++ + "u");
        }
        if (!manifest.mobs().isEmpty()) {
            defines.put("MOB_NAMES", Integer.toString(manifest.mobs().size()));
            int mob = 1;
            for (String name : manifest.mobs().keySet()) {
                defines.put("MOB_" + name.toUpperCase(java.util.Locale.ROOT), mob++ + "u");
            }
        }
        PackManifest.Shadows shadows;
        try {
            shadows = manifest.shadows().with(defines);
        } catch (IllegalArgumentException e) {
            throw new IOException(e.getMessage(), e);
        }
        defines.put("SHADOW_CASCADES", Integer.toString(shadows.cascades().size()));
        defines.put("SHADOW_SIZE", Integer.toString(shadows.size()));
        defines.put("MATERIAL_HAND", PackManifest.HAND_MATERIAL + "u");
        defines.put("MATERIAL_ENTITY", PackManifest.ENTITY_MATERIAL + "u");
        return new NativePack(id, mode.name(), manifest, mode, shadows, files, java.util.Collections.unmodifiableMap(defines), List.copyOf(warnings));
    }

    private static String defaultOf(PackManifest.Option option, PackManifest.Mode mode) {
        return mode.defines().getOrDefault(option.name(), option.defaultValue());
    }

    /** What an option is in this mode unless the player chooses something else. */
    public String defaultOf(PackManifest.Option option) {
        return defaultOf(option, mode);
    }

    /** What an option is now. */
    public String valueOf(PackManifest.Option option) {
        return defines.get(option.name());
    }

    private static PackManifest.Mode mode(PackManifest manifest, String id) {
        int at = id.lastIndexOf(SEPARATOR);
        if (at < 0) {
            return manifest.modes().get(0);
        }
        String wanted = id.substring(at + 1);
        for (PackManifest.Mode mode : manifest.modes()) {
            if (mode.id().equals(wanted)) {
                return mode;
            }
        }
        throw new IllegalArgumentException("there is no mode " + wanted);
    }

    /**
     * The materials as block entries: {@code name}, {@code namespace:name}, {@code #tag}, each with
     * {@code [property=value,other=value|value]}. Ids count from 1 in the manifest's order, as in {@link #defines}.
     */
    IdMappings materials(java.util.function.Consumer<String> warn) {
        List<IdMappings.Entry> blocks = new ArrayList<>();
        List<IdMappings.Entry> tags = new ArrayList<>();
        int id = 0;
        for (Map.Entry<String, List<String>> material : manifest.materials().entrySet()) {
            id++;
            for (String text : material.getValue()) {
                IdMappings.Entry entry = blockEntry(id, text);
                if (entry == null) {
                    warn.accept("material " + material.getKey() + ": cannot read '" + text + "'");
                } else {
                    (text.startsWith("#") ? tags : blocks).add(entry);
                }
            }
        }
        return new IdMappings(List.copyOf(blocks), List.copyOf(tags), Map.of());
    }

    /** The names for mobs and other entities as entries with their types; ids count from 1 as in {@link #defines}. */
    IdMappings mobs(java.util.function.Consumer<String> warn) {
        List<IdMappings.Entry> types = new ArrayList<>();
        int id = 0;
        for (Map.Entry<String, List<String>> mob : manifest.mobs().entrySet()) {
            id++;
            for (String text : mob.getValue()) {
                IdMappings.Entry entry = text.startsWith("#") ? null : blockEntry(id, text);
                if (entry == null || !entry.properties().isEmpty()) {
                    warn.accept("mob " + mob.getKey() + ": cannot read '" + text + "'");
                } else {
                    types.add(entry);
                }
            }
        }
        return new IdMappings(List.copyOf(types), List.of(), Map.of());
    }

    static IdMappings.Entry blockEntry(int id, String text) {
        String name = text.startsWith("#") ? text.substring(1) : text;
        Map<String, Set<String>> properties = new LinkedHashMap<>();
        int bracket = name.indexOf('[');
        if (bracket >= 0) {
            if (!name.endsWith("]")) {
                return null;
            }
            for (String property : name.substring(bracket + 1, name.length() - 1).split(",")) {
                int equals = property.indexOf('=');
                if (equals <= 0) {
                    return null;
                }
                properties.put(property.substring(0, equals).strip(),
                        new LinkedHashSet<>(List.of(property.substring(equals + 1).strip().split("\\|"))));
            }
            name = name.substring(0, bracket);
        }
        int colon = name.indexOf(':');
        String namespace = colon < 0 ? "minecraft" : name.substring(0, colon);
        String path = name.substring(colon + 1);
        return namespace.isEmpty() || path.isEmpty() ? null : new IdMappings.Entry(id, namespace, path, properties);
    }
}
