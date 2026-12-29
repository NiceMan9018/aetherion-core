package com.NiceMan9018.AetherionCore.aetherion_core.shader.target;

import com.NiceMan9018.AetherionCore.aetherion_core.shader.pack.PackProperties;
import com.NiceMan9018.AetherionCore.aetherion_core.shader.pack.ProgramDirectives;
import com.NiceMan9018.AetherionCore.aetherion_core.shader.pack.ProgramSet;
import com.NiceMan9018.AetherionCore.aetherion_core.shader.pack.ProgramSource;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

/**
 * A pack's shadow map settings for one program set (Phase 4b.5d), from GLSL constants and
 * {@code shaders.properties}:
 * <ul>
 *   <li>{@code shadowMapResolution} (default 1024; the maps are square);</li>
 *   <li>{@code shadowHardwareFiltering}: linear filtering for {@code sampler2DShadow} reads;</li>
 *   <li>{@code shadowcolorN{Format,Clear,ClearColor}}: like colortex, but cleared to white by default;</li>
 *   <li>{@code shadow.enabled}, {@code shadowTerrain}, {@code shadowTranslucent} (default true);</li>
 *   <li>{@code shadowEntities}, {@code shadowBlockEntities} (default true), {@code shadowPlayer} (default false;
 *       draws the camera's entity even when entities are off) — Phase 4c.1.</li>
 *   <li>{@code shadow.culling} (9.2, IP.4): see {@link Culling} and {@link ShadowDistances};</li>
 *   <li>{@code shadowDistanceRenderMul}, {@code entityShadowDistanceMul}, {@code voxelDistance} (IP.4);</li>
 *   <li>{@code shadowtexN}/{@code shadowcolorN} {@code Nearest} and {@code Mipmap} (IP.4): linear without mipmaps
 *       by default, as in Iris.</li>
 * </ul>
 * There is a shadow pass only when the set has a {@code shadow} program and {@code shadow.enabled}
 * is not false.
 */
public final class ShadowSettings {
    public static final int MAX_COLORS = 8;

    /** {@code shadow.culling}: unset, {@code false}/{@code distance}, {@code true}/{@code advanced}, {@code reversed}. */
    public enum Culling { DEFAULT, DISTANCE, ADVANCED, REVERSED }

    public static final class Color {
        public boolean nearest;
        public boolean mipmap;
        public TargetFormat format = TargetFormat.RGBA8;
        public boolean clear = true;
        public final float[] clearColor = {1.0F, 1.0F, 1.0F, 1.0F};
        /** Some program mentions it, or the shadow program writes it: allocated. */
        public boolean used;
    }

    public int resolution = 1024;
    public boolean hardwareFiltering;
    public boolean enabled;
    public boolean terrain = true;
    public boolean translucent = true;
    public boolean entities = true;
    public boolean blockEntities = true;
    /** {@code shadowLightBlockEntities}: with {@code shadowBlockEntities=false}, still those that give light. */
    public boolean lightBlockEntities;
    public boolean player;
    public Culling culling = Culling.DEFAULT;
    /** A shadow geometry shader or custom images: the shadow pass probably voxelizes around the player. */
    public boolean voxelizes;
    public float voxelDistance;
    /** {@code shadowDistanceRenderMul}; negative: not set. */
    public float distanceRenderMul = -1.0F;
    public float entityDistanceMul = 1.0F;
    public final boolean[] depthNearest = new boolean[2];
    public final boolean[] depthMipmap = new boolean[2];
    public final Color[] colors = new Color[MAX_COLORS];
    public final List<String> warnings = new ArrayList<>();

    private ShadowSettings() {
        for (int i = 0; i < MAX_COLORS; i++) {
            colors[i] = new Color();
        }
    }

    public static ShadowSettings of(ProgramSet programs, PackProperties properties) {
        ShadowSettings settings = new ShadowSettings();
        ProgramSource shadow = programs.resolve("shadow_solid");
        if (shadow == null) {
            shadow = programs.resolve("shadow_cutout");
        }
        settings.enabled = shadow != null && !"false".equals(trimmed(properties.get("shadow.enabled")));
        settings.terrain = !"false".equals(trimmed(properties.get("shadowTerrain")));
        settings.translucent = !"false".equals(trimmed(properties.get("shadowTranslucent")));
        settings.entities = !"false".equals(trimmed(properties.get("shadowEntities")));
        settings.blockEntities = !"false".equals(trimmed(properties.get("shadowBlockEntities")));
        settings.lightBlockEntities = "true".equals(trimmed(properties.get("shadowLightBlockEntities")));
        settings.player = "true".equals(trimmed(properties.get("shadowPlayer")));
        String culling = trimmed(properties.get("shadow.culling"));
        // As in Iris: a pack that declares custom images and says nothing about culling probably voxelizes
        // around the player in its shadow pass, so it gets distance culling only.
        boolean declaresImages = properties.all().keySet().stream().anyMatch(key -> key.startsWith("image."));
        settings.culling = culling == null ? Culling.DEFAULT : switch (culling) {
            case "false", "distance" -> Culling.DISTANCE;
            case "true", "advanced" -> Culling.ADVANCED;
            case "reversed" -> Culling.REVERSED;
            default -> Culling.DEFAULT;
        };
        settings.voxelizes = declaresImages || shadow != null && shadow.geometry() != null;
        for (ProgramSource program : programs.programs().values()) {
            String text = program.vertex().text() + "\n" + program.fragment().text();
            for (int i = 0; i < MAX_COLORS; i++) {
                if (mentions(text, "shadowcolor" + i) || i == 0 && mentions(text, "shadowcolor")) {
                    settings.colors[i].used = true;
                }
            }
            for (Map.Entry<String, ProgramDirectives.Const> entry : program.directives().consts().entrySet()) {
                settings.applyConst(entry.getKey(), entry.getValue().value(), program.name());
            }
        }
        if (shadow != null) {
            int[] written = shadow.directives().renderTargets();
            for (int target : written != null ? written : new int[]{0}) {
                if (target >= 0 && target < MAX_COLORS) {
                    settings.colors[target].used = true;
                }
            }
        }
        return settings;
    }

    private void applyConst(String name, String value, String program) {
        switch (name) {
            case "shadowMapResolution" -> {
                Integer parsed = TargetSettings.parseInt(value);
                if (parsed != null && parsed >= 16 && parsed <= 16384) {
                    resolution = parsed;
                } else {
                    warnings.add(program + ": cannot use shadowMapResolution = " + value);
                }
                return;
            }
            case "shadowHardwareFiltering", "shadowHardwareFiltering0", "shadowHardwareFiltering1" -> {
                hardwareFiltering |= value.trim().equals("true");
                return;
            }
            case "voxelDistance" -> {
                voxelDistance = parseFloat(value, voxelDistance);
                return;
            }
            case "shadowDistanceRenderMul" -> {
                distanceRenderMul = parseFloat(value, distanceRenderMul);
                return;
            }
            case "entityShadowDistanceMul" -> {
                entityDistanceMul = parseFloat(value, entityDistanceMul);
                return;
            }
            default -> {
            }
        }
        if (applySampling(name, value.trim().equals("true"))) {
            return;
        }
        for (String suffix : new String[]{"Format", "ClearColor", "Clear"}) {
            if (!name.startsWith("shadowcolor") || !name.endsWith(suffix)) {
                continue;
            }
            String buffer = name.substring("shadowcolor".length(), name.length() - suffix.length());
            int index;
            try {
                index = buffer.isEmpty() ? 0 : Integer.parseInt(buffer);
            } catch (NumberFormatException e) {
                return;
            }
            if (index < 0 || index >= MAX_COLORS) {
                return;
            }
            Color color = colors[index];
            switch (suffix) {
                case "Format" -> {
                    TargetFormat format = TargetFormat.byName(value.trim());
                    if (format == null) {
                        warnings.add(program + ": unknown format " + value + " for shadowcolor" + index);
                    } else {
                        color.format = format;
                    }
                }
                case "Clear" -> color.clear = !value.trim().equals("false");
                case "ClearColor" -> {
                    float[] parsed = TargetSettings.parseVec4(value);
                    if (parsed == null) {
                        warnings.add(program + ": cannot read " + name + " = " + value);
                    } else {
                        System.arraycopy(parsed, 0, color.clearColor, 0, 4);
                    }
                }
                default -> {
                }
            }
            return;
        }
    }

    /** A float constant, also written as {@code float(1)}; {@code fallback} when it is not a plain number. */
    public static float parseFloat(String value, float fallback) {
        String text = value.trim().replaceAll("^(?:float|int)\\s*\\((.*)\\)$", "$1").trim().replaceAll("[fF]$", "");
        try {
            return Float.parseFloat(text);
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    /** The shadow maps' filtering constants; false when {@code name} is none of them. */
    private boolean applySampling(String name, boolean on) {
        switch (name) {
            case "generateShadowMipmap" -> Arrays.fill(depthMipmap, on);
            case "shadowtexMipmap" -> depthMipmap[0] = on;
            case "shadowtexNearest" -> depthNearest[0] = on;
            case "generateShadowColorMipmap" -> {
                for (Color color : colors) {
                    color.mipmap = on;
                }
            }
            default -> {
                for (int i = 0; i < 2; i++) {
                    if (name.equals("shadowtex" + i + "Mipmap")) {
                        depthMipmap[i] = on;
                        return true;
                    }
                    if (name.equals("shadowtex" + i + "Nearest") || name.equals("shadow" + i + "MinMagNearest")) {
                        depthNearest[i] = on;
                        return true;
                    }
                }
                for (int i = 0; i < MAX_COLORS; i++) {
                    if (name.equals("shadowcolor" + i + "Mipmap") || name.equals("shadowColor" + i + "Mipmap")) {
                        colors[i].mipmap = on;
                        return true;
                    }
                    if (name.equals("shadowcolor" + i + "Nearest") || name.equals("shadowColor" + i + "Nearest")
                            || name.equals("shadowColor" + i + "MinMagNearest")) {
                        colors[i].nearest = on;
                        return true;
                    }
                }
                return false;
            }
        }
        return true;
    }

    private static String trimmed(String value) {
        return value == null ? null : value.trim();
    }

    private static boolean mentions(String text, String word) {
        int at = text.indexOf(word);
        while (at >= 0) {
            int end = at + word.length();
            boolean before = at == 0 || !Character.isLetterOrDigit(text.charAt(at - 1)) && text.charAt(at - 1) != '_';
            boolean after = end == text.length() || !Character.isLetterOrDigit(text.charAt(end)) && text.charAt(end) != '_';
            if (before && after) {
                return true;
            }
            at = text.indexOf(word, at + 1);
        }
        return false;
    }
}
