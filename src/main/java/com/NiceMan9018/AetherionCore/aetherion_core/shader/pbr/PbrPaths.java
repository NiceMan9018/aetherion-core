package com.NiceMan9018.AetherionCore.aetherion_core.shader.pbr;

import org.jetbrains.annotations.Nullable;

/** File names of normal ({@code stone_n.png}) and specular ({@code stone_s.png}) maps. */
public final class PbrPaths {
    public static final String NORMAL = "_n";
    public static final String SPECULAR = "_s";
    private static final String EXTENSION = ".png";

    private PbrPaths() {
    }

    /** {@code a/stone.png} → {@code a/stone_n.png}; null for anything but a png. */
    @Nullable
    public static String companion(String path, String suffix) {
        return path.endsWith(EXTENSION) ? path.substring(0, path.length() - EXTENSION.length()) + suffix + EXTENSION : null;
    }

    /** The texture a path would be the map of, or null when it has neither ending. */
    @Nullable
    public static String base(String path) {
        for (String suffix : new String[]{NORMAL, SPECULAR}) {
            if (path.endsWith(suffix + EXTENSION)) {
                return path.substring(0, path.length() - suffix.length() - EXTENSION.length()) + EXTENSION;
            }
        }
        return null;
    }
}
