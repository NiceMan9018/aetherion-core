package com.NiceMan9018.AetherionCore.aetherion_core.shader.pack;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import java.util.regex.Pattern;
import javax.annotation.Nullable;

/**
 * Images a pack ships for its programs to sample, from {@code shaders.properties}:
 * <ul>
 *   <li>{@code texture.noise=<path>}: replaces {@code noisetex}.</li>
 *   <li>{@code texture.<stage>.<sampler>=<path>}: in the programs of that stage, the sampler (a
 *       buffer name such as {@code gaux4} or {@code colortex3}) reads the image instead.</li>
 *   <li>{@code customTexture.<name>=<path>}: a new sampler {@code <name>} in every program.</li>
 * </ul>
 * A path is relative to {@code shaders/} (a leading '/' is allowed); a {@code namespace:path} value
 * names a game texture, such as {@code minecraft:textures/atlas/blocks.png}. A {@code <path>.mcmeta}
 * next to an image sets {@code blur} (linear filtering) and {@code clamp} (else repeat), both off by
 * default (on for raw textures).
 *
 * <p>A raw texture is a file of plain texels: {@code <path> TEXTURE_3D <internal format> <width> <height>
 * <depth> <pixel format> <pixel type>}, with one size less for each dimension less. A 3D one only stands in for a
 * {@code sampler3D}; a program that declares the same name as {@code sampler2D} keeps reading the buffer. So
 * {@code texture.<stage>.<sampler>.<0-9>} may name several textures of one sampler.
 * The bytes are read when the pack loads, since the loaded pack keeps no files open.
 */
public record PackTextures(@Nullable Texture noise, Map<String, Map<String, Texture>> byStage, Map<String, Texture> custom) {
    public static final PackTextures NONE = new PackTextures(null, Map.of(), Map.of());

    /** Stage names the directives use; prepare, gbuffers (also the shadow pass), deferred and composite (also final) are drawn. */
    public static final Set<String> STAGES = Set.of("setup", "begin", "shadowcomp", "prepare", "gbuffers", "deferred", "composite");

    private static final Pattern RESOURCE = Pattern.compile("[a-z0-9_.-]+:[a-z0-9_./-]+");

    /**
     * @param path     as written in the directive (for messages)
     * @param png      the image file, or null for a game texture
     * @param resource the game texture's id, or null for an image file
     * @param raw      plain texels, or null
     */
    public record Texture(String path, @Nullable byte[] png, @Nullable String resource, boolean blur, boolean clamp,
                          @Nullable Raw raw) {
    }

    /** As {@code RGB16F}, {@code rgb}, {@code half_float}; unused sizes are 1. */
    public record Raw(byte[] data, int dimensions, String internalFormat, int width, int height, int depth,
                      String format, String type) {
    }

    private static final Map<String, Integer> CHANNELS = Map.ofEntries(Map.entry("red", 1), Map.entry("rg", 2), Map.entry("rgb", 3),
            Map.entry("bgr", 3), Map.entry("rgba", 4), Map.entry("bgra", 4), Map.entry("red_integer", 1), Map.entry("rg_integer", 2),
            Map.entry("rgb_integer", 3), Map.entry("rgba_integer", 4));
    private static final Map<String, Integer> TYPE_BYTES = Map.of("byte", 1, "unsigned_byte", 1, "short", 2, "unsigned_short", 2,
            "half_float", 2, "int", 4, "unsigned_int", 4, "float", 4);

    public boolean isEmpty() {
        return noise == null && byStage.isEmpty() && custom.isEmpty();
    }

    /**
     * The texture a program of {@code stage} samples under {@code sampler}, or null. A stage
     * override wins over a custom texture of the same name.
     *
     * Buffer aliases match: {@code gaux4} and {@code colortex7} are one buffer.
     */
    @Nullable
    public Texture lookup(String stage, String sampler) {
        return lookup(stage, sampler, Set.of());
    }

    /** {@code written}: colour targets earlier passes of the stage wrote; they are read, not replaced. */
    @Nullable
    public Texture lookup(String stage, String sampler, Set<Integer> written) {
        return lookup(stage, sampler, written, 2);
    }

    /** {@code dimensions}: of the sampler, 1 to 3. Only a texture of as many dimensions is found. */
    @Nullable
    public Texture lookup(String stage, String sampler, Set<Integer> written, int dimensions) {
        if (dimensions != 2) { // buffers have two: none of them is meant here
            Texture texture = byStage.getOrDefault(stage, Map.of()).get(key(canonical(sampler), dimensions));
            return texture != null ? texture : custom.get(key(sampler, dimensions));
        }
        Map<String, Texture> stageTextures = byStage.get(stage);
        if (stageTextures != null && !written.contains(ProgramDirectives.targetIndex(sampler))) {
            Texture texture = stageTextures.get(canonical(sampler));
            if (texture != null) {
                return texture;
            }
        }
        Texture texture = custom.get(sampler);
        if (texture != null) {
            return texture;
        }
        return sampler.equals("noisetex") ? noise : null;
    }

    /** The name a buffer override is kept under: {@code colortex<n>} for any alias of buffer n. */
    public static String canonical(String sampler) {
        int target = ProgramDirectives.targetIndex(sampler);
        return target >= 0 ? "colortex" + target : sampler;
    }

    private static String key(String sampler, int dimensions) {
        return dimensions == 2 ? sampler : sampler + "@" + dimensions + "D";
    }

    private static String key(String sampler, Texture texture) {
        return key(sampler, texture.raw() != null ? texture.raw().dimensions() : 2);
    }

    /** Reads every texture directive of the pack. */
    public static PackTextures read(ShaderPackSource source, PackProperties properties, Consumer<String> warnings)
            throws IOException {
        Texture noise = null;
        Map<String, Map<String, Texture>> byStage = new LinkedHashMap<>();
        Map<String, Texture> custom = new LinkedHashMap<>();
        for (Map.Entry<String, String> entry : properties.all().entrySet()) {
            String key = entry.getKey();
            String value = entry.getValue();
            if (key.equals("texture.noise")) {
                noise = texture(source, key, value, warnings);
            } else if (key.startsWith("texture.")) {
                String rest = key.substring("texture.".length());
                int dot = rest.indexOf('.');
                String stage = dot < 0 ? rest : rest.substring(0, dot);
                if (dot < 0 || dot == rest.length() - 1 || !STAGES.contains(stage)) {
                    warnings.accept(key + ": unknown texture stage '" + stage + "' (ignored)");
                    continue;
                }
                Texture texture = texture(source, key, value, warnings);
                if (texture != null) {
                    String sampler = rest.substring(dot + 1).replaceFirst("\\.[0-9]$", "");
                    byStage.computeIfAbsent(stage, s -> new LinkedHashMap<>())
                            .put(key(canonical(sampler), texture), texture);
                }
            } else if (key.startsWith("customTexture.")) {
                String name = key.substring("customTexture.".length());
                Texture texture = name.isEmpty() ? null : texture(source, key, value, warnings);
                if (texture != null) {
                    custom.put(key(name, texture), texture);
                }
            }
        }
        if (noise == null && byStage.isEmpty() && custom.isEmpty()) {
            return NONE;
        }
        byStage.replaceAll((stage, textures) -> Collections.unmodifiableMap(textures));
        return new PackTextures(noise, Collections.unmodifiableMap(byStage), Collections.unmodifiableMap(custom));
    }

    @Nullable
    private static Texture texture(ShaderPackSource source, String key, String value, Consumer<String> warnings) throws IOException {
        String path = value.strip();
        if (path.isEmpty()) {
            return null;
        }
        String[] words = path.split("\\s+");
        if (words.length > 1) {
            path = words[0];
        } else if (RESOURCE.matcher(path).matches()) {
            return new Texture(path, null, path, false, false, null);
        }
        String file = ShaderPackSource.normalize(path.startsWith("/") ? path.substring(1) : path);
        byte[] png = file == null || file.isEmpty() ? null : source.readBinary(file);
        if (png == null) {
            warnings.accept(key + ": " + path + " not found in the pack (ignored)");
            return null;
        }
        Raw raw = null;
        if (words.length > 1) {
            raw = raw(png, words);
            if (raw == null) {
                warnings.accept(key + ": raw texture '" + value.strip() + "' has an unknown form or not " + png.length + " bytes (ignored)");
                return null;
            }
        }
        boolean blur = raw != null;
        boolean clamp = raw != null;
        String meta = source.read(file + ".mcmeta").orElse(null);
        if (meta != null) {
            try {
                JsonElement root = JsonParser.parseString(meta);
                JsonObject texture = root.isJsonObject() && root.getAsJsonObject().has("texture")
                        ? root.getAsJsonObject().getAsJsonObject("texture") : null;
                if (texture != null) {
                    blur = texture.has("blur") && texture.get("blur").getAsBoolean();
                    clamp = texture.has("clamp") && texture.get("clamp").getAsBoolean();
                }
            } catch (RuntimeException e) {
                warnings.accept(file + ".mcmeta could not be read: " + String.valueOf(e.getMessage()).toLowerCase(Locale.ROOT));
            }
        }
        return new Texture(path, raw != null ? null : png, null, blur, clamp, raw);
    }

    /** The texels described by {@code path TYPE internalFormat size... format type}, or null when that does not fit the file. */
    @Nullable
    private static Raw raw(byte[] data, String[] words) {
        int dimensions = switch (words[1].toUpperCase(Locale.ROOT)) {
            case "TEXTURE_1D" -> 1;
            case "TEXTURE_2D" -> 2;
            case "TEXTURE_3D" -> 3;
            default -> 0;
        };
        if (dimensions == 0 || words.length != 5 + dimensions) {
            return null;
        }
        int[] size = {1, 1, 1};
        try {
            for (int i = 0; i < dimensions; i++) {
                size[i] = Integer.parseInt(words[3 + i]);
                if (size[i] < 1 || size[i] > 16384) {
                    return null;
                }
            }
        } catch (NumberFormatException e) {
            return null;
        }
        String format = words[3 + dimensions].toLowerCase(Locale.ROOT);
        String type = words[4 + dimensions].toLowerCase(Locale.ROOT);
        long bytes = (long) size[0] * size[1] * size[2] * CHANNELS.getOrDefault(format, 0) * TYPE_BYTES.getOrDefault(type, 0);
        return bytes == 0 || bytes != data.length ? null
                : new Raw(data, dimensions, words[2].toUpperCase(Locale.ROOT), size[0], size[1], size[2], format, type);
    }
}
