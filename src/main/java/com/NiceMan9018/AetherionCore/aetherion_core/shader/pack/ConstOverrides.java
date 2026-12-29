package com.NiceMan9018.AetherionCore.aetherion_core.shader.pack;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Phase 8.1: the player's limits on a pack's shadow constants (Video Settings, Shaders tab). They are
 * written into the pack's own {@code const} declarations before the program is parsed, so the pack's
 * GLSL, its uniforms and Aetherion's shadow targets all see the same value.
 *
 * @param shadowResolution  {@code shadowMapResolution} to use, or 0 for the pack's own
 * @param shadowDistanceCap upper limit on {@code shadowDistance} in blocks, or 0 for none
 */
public record ConstOverrides(int shadowResolution, float shadowDistanceCap) {
    public static final ConstOverrides NONE = new ConstOverrides(0, 0.0F);
    /** OptiFine's default when a pack declares no {@code shadowDistance}. */
    public static final float DEFAULT_SHADOW_DISTANCE = 160.0F;

    public boolean active() {
        return shadowResolution > 0 || shadowDistanceCap > 0.0F;
    }

    /** The shadow distance a pack ends up with. */
    public float shadowDistance(float pack) {
        return shadowDistanceCap > 0.0F ? Math.min(pack, shadowDistanceCap) : pack;
    }

    /** New values for the consts this program declares, by name; empty when nothing changes. */
    Map<String, String> replacements(ProgramDirectives directives) {
        Map<String, String> out = new LinkedHashMap<>();
        ProgramDirectives.Const resolution = directives.consts().get("shadowMapResolution");
        if (shadowResolution > 0 && resolution != null) {
            out.put("shadowMapResolution", literal(resolution.type(), shadowResolution));
        }
        ProgramDirectives.Const distance = directives.consts().get("shadowDistance");
        if (shadowDistanceCap > 0.0F && distance != null) {
            Float pack = number(distance.value());
            if (pack == null || pack > shadowDistanceCap) {
                out.put("shadowDistance", literal(distance.type(), shadowDistanceCap));
            }
        }
        return out;
    }

    /** {@code text} with each named const's initializer replaced (also in commented-out declarations). */
    static String rewrite(String text, Map<String, String> replacements) {
        String out = text;
        for (Map.Entry<String, String> entry : replacements.entrySet()) {
            Pattern pattern = Pattern.compile("(\\bconst\\s+(?:int|float)\\s+" + Pattern.quote(entry.getKey()) + "\\s*=\\s*)([^;]+)(;)");
            Matcher matcher = pattern.matcher(out);
            out = matcher.replaceAll(m -> Matcher.quoteReplacement(m.group(1) + entry.getValue() + m.group(3)));
        }
        return out;
    }

    static Float number(String value) {
        try {
            return Float.parseFloat(value.trim().replaceAll("[fF]$", ""));
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static String literal(String type, float value) {
        return type.equals("int") ? Integer.toString(Math.round(value)) : String.format(Locale.ROOT, "%.1f", value);
    }
}
