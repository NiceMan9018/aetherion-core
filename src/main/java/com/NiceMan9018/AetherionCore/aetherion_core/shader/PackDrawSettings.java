package com.NiceMan9018.AetherionCore.aetherion_core.shader;

import com.NiceMan9018.AetherionCore.aetherion_core.nativepack.NativePacks;
import com.NiceMan9018.AetherionCore.aetherion_core.shader.pack.PackProperties;
import com.NiceMan9018.AetherionCore.aetherion_core.shader.pack.ShaderPack;
import javax.annotation.Nullable;
import net.minecraft.client.CloudStatus;

/**
 * The {@code shaders.properties} switches for what vanilla draws around the world (IP.3), with Iris's
 * defaults. Every query answers with vanilla's behaviour while no pack is selected.
 *
 * <ul>
 *   <li>{@code vignette}, {@code underwaterOverlay}: default <b>false</b> under a pack.</li>
 *   <li>{@code sun}, {@code moon}, {@code stars}, {@code sky}: default true. {@code sky=false} drops
 *       the sky disc, the sunrise fan, the void disc and the horizon.</li>
 *   <li>{@code rain.depth}: default false; true makes rain and snow write depth.</li>
 *   <li>{@code clouds}: {@code off}, {@code fast} or {@code fancy} replaces the player's setting.</li>
 * </ul>
 * {@code beacon.beam.depth} is not here: Iris 1.8.14 parses it and does not use it.
 */
public final class PackDrawSettings {
    private PackDrawSettings() {
    }

    public static boolean vignette() {
        return flag("vignette", false, true);
    }

    public static boolean underwaterOverlay() {
        return flag("underwaterOverlay", false, true);
    }

    public static boolean sun() {
        return flag("sun", true, true);
    }

    public static boolean moon() {
        return flag("moon", true, true);
    }

    public static boolean stars() {
        return flag("stars", true, true);
    }

    public static boolean sky() {
        return flag("sky", true, true);
    }

    public static boolean rainDepth() {
        return flag("rain.depth", false, false);
    }

    /** The cloud setting the pack forces, or null to keep the player's. */
    @Nullable
    public static CloudStatus clouds() {
        ShaderPack pack = ShaderPackManager.current();
        return pack == null ? null : clouds(pack.properties());
    }

    @Nullable
    static CloudStatus clouds(PackProperties properties) {
        String value = properties.get("clouds");
        if (value == null) {
            return null;
        }
        return switch (value) {
            case "off" -> CloudStatus.OFF;
            case "fast" -> CloudStatus.FAST;
            case "fancy" -> CloudStatus.FANCY;
            default -> null;
        };
    }

    private static boolean flag(String key, boolean underPack, boolean vanilla) {
        ShaderPack pack = ShaderPackManager.current();
        if (pack == null) {
            return NativePacks.isActive() ? underPack : vanilla;
        }
        return pack.properties().getBoolean(key, underPack);
    }
}
