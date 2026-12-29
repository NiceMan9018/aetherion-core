package com.NiceMan9018.AetherionCore.aetherion_core.shader.pack;

import java.util.Locale;
import java.util.function.Consumer;
import javax.annotation.Nullable;

/**
 * What {@code shaders.properties} says about Distant Horizons (IP.6).
 *
 * @param shadow {@code dhShadow.enabled}: distant terrain in the shadow map; null = the pack does not say
 * @param clouds {@code dhClouds}: DH's own clouds; null = the pack does not say, {@code clouds} decides
 */
public record DhSettings(@Nullable Boolean shadow, @Nullable Boolean clouds) {
    public static DhSettings of(PackProperties properties, Consumer<String> warnings) {
        return new DhSettings(read(properties, "dhShadow.enabled", warnings), read(properties, "dhClouds", warnings));
    }

    @Nullable
    private static Boolean read(PackProperties properties, String key, Consumer<String> warnings) {
        String value = properties.get(key);
        if (value == null) {
            return null;
        }
        switch (value.strip().toLowerCase(Locale.ROOT)) {
            case "true", "on", "fancy", "fast":
                return true;
            case "false", "off":
                return false;
            default:
                warnings.accept(key + ": cannot read '" + value + "'");
                return null;
        }
    }
}
