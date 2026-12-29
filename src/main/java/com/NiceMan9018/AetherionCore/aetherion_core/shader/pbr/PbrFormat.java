package com.NiceMan9018.AetherionCore.aetherion_core.shader.pbr;

import java.util.List;
import java.util.Locale;
import org.jetbrains.annotations.Nullable;

/**
 * The material format a resource pack declares in {@code optifine/texture.properties}
 * ({@code format=lab-pbr/1.3}), told to shader packs as {@code MC_TEXTURE_FORMAT_LAB_PBR} and
 * {@code MC_TEXTURE_FORMAT_LAB_PBR_1_3}. labPBR is the only format known, as in Iris.
 */
public record PbrFormat(@Nullable String version) {
    /** The declared format, or null when it is missing or unknown. */
    @Nullable
    public static PbrFormat parse(@Nullable String declared) {
        if (declared == null) {
            return null;
        }
        String[] parts = declared.strip().split("/", 2);
        if (!parts[0].equals("lab-pbr")) {
            return null;
        }
        return new PbrFormat(parts.length > 1 && !parts[1].isBlank() ? parts[1].strip() : null);
    }

    public List<String> macros() {
        String name = "MC_TEXTURE_FORMAT_LAB_PBR";
        return version == null ? List.of(name)
                : List.of(name, name + "_" + version.toUpperCase(Locale.ROOT).replaceAll("[^A-Z0-9]", "_"));
    }
}
