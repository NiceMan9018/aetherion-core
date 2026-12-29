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
 * default. Raw textures ({@code path TYPE FORMAT size...}) are not supported and are reported.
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
     */
    public record Texture(String path, @Nullable byte[] png, @Nullable String resource, boolean blur, boolean clamp) {
    }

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
                    byStage.computeIfAbsent(stage, s -> new LinkedHashMap<>())
                            .put(canonical(rest.substring(dot + 1)), texture);
                }
            } else if (key.startsWith("customTexture.")) {
                String name = key.substring("customTexture.".length());
                Texture texture = name.isEmpty() ? null : texture(source, key, value, warnings);
                if (texture != null) {
                    custom.put(name, texture);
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
        if (path.chars().anyMatch(Character::isWhitespace)) {
            warnings.accept(key + ": raw textures ('" + path + "') are not supported (ignored)");
            return null;
        }
        if (RESOURCE.matcher(path).matches()) {
            return new Texture(path, null, path, false, false);
        }
        String file = ShaderPackSource.normalize(path.startsWith("/") ? path.substring(1) : path);
        byte[] png = file == null || file.isEmpty() ? null : source.readBinary(file);
        if (png == null) {
            warnings.accept(key + ": " + path + " not found in the pack (ignored)");
            return null;
        }
        boolean blur = false;
        boolean clamp = false;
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
        return new Texture(path, png, null, blur, clamp);
    }
}
