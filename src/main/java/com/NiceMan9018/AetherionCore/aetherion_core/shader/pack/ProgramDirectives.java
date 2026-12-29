package com.NiceMan9018.AetherionCore.aetherion_core.shader.pack;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import javax.annotation.Nullable;

/**
 * What a program declares about itself, read from its preprocessed source (directives inside
 * inactive {@code #if} branches don't count):
 * <ul>
 *   <li>the colour targets its fragment shader writes: {@code /* RENDERTARGETS: 0,1,12 *&#47;} or
 *       the older {@code /* DRAWBUFFERS:017 *&#47;} (one digit per target); the last one wins;</li>
 *   <li>{@code const} declarations, also when written inside a comment — packs set render-target
 *       formats ({@code colortex0Format = RGBA16F}), clears, mipmaps, shadow-map size and other
 *       pipeline settings this way.</li>
 * </ul>
 */
public final class ProgramDirectives {
    private static final Pattern RENDERTARGETS = Pattern.compile("/\\*\\s*RENDERTARGETS\\s*:\\s*([0-9,\\s]+?)\\s*\\*/");
    private static final Pattern DRAWBUFFERS = Pattern.compile("/\\*\\s*DRAWBUFFERS\\s*:\\s*([0-9]+)\\s*\\*/");
    private static final Pattern CONST = Pattern.compile(
            "\\bconst\\s+(bool|int|float|vec2|vec3|vec4|ivec2|ivec3|ivec4)\\s+([A-Za-z_]\\w*)\\s*=\\s*([^;]+);");

    /** Legacy names for the first eight colour targets. */
    private static final String[] LEGACY_TARGETS = {"gcolor", "gdepth", "gnormal", "composite", "gaux1", "gaux2",
            "gaux3", "gaux4"};

    /** Internal formats a pack may name for a colour target. */
    public static final Set<String> TARGET_FORMATS = Set.of(
            "R8", "RG8", "RGB8", "RGBA8", "R8_SNORM", "RG8_SNORM", "RGB8_SNORM", "RGBA8_SNORM",
            "R16", "RG16", "RGB16", "RGBA16", "R16_SNORM", "RG16_SNORM", "RGB16_SNORM", "RGBA16_SNORM",
            "R16F", "RG16F", "RGB16F", "RGBA16F", "R32F", "RG32F", "RGB32F", "RGBA32F",
            "R8I", "RG8I", "RGB8I", "RGBA8I", "R8UI", "RG8UI", "RGB8UI", "RGBA8UI",
            "R16I", "RG16I", "RGB16I", "RGBA16I", "R16UI", "RG16UI", "RGB16UI", "RGBA16UI",
            "R32I", "RG32I", "RGB32I", "RGBA32I", "R32UI", "RG32UI", "RGB32UI", "RGBA32UI",
            "R3_G3_B2", "RGB5_A1", "RGB10_A2", "RGB10_A2UI", "R11F_G11F_B10F", "RGB9_E5");

    /** One const declaration. */
    public record Const(String type, String value) {
    }

    @Nullable
    private final int[] renderTargets;
    private final Map<String, Const> consts;

    private ProgramDirectives(@Nullable int[] renderTargets, Map<String, Const> consts) {
        this.renderTargets = renderTargets;
        this.consts = consts;
    }

    public static final ProgramDirectives NONE = new ProgramDirectives(null, Map.of());

    /**
     * @param vertex   preprocessed vertex source (consts only)
     * @param fragment preprocessed fragment source (consts win over the vertex shader's)
     * @param macros   macros in effect at the end of preprocessing, for const values written as a macro
     */
    public static ProgramDirectives parse(String vertex, @Nullable String geometry, String fragment,
                                          Map<String, String> macros) {
        Map<String, Const> consts = new LinkedHashMap<>();
        collectConsts(vertex, macros, consts);
        if (geometry != null) {
            collectConsts(geometry, macros, consts);
        }
        collectConsts(fragment, macros, consts);
        return new ProgramDirectives(renderTargets(fragment), Collections.unmodifiableMap(consts));
    }

    @Nullable
    private static int[] renderTargets(String fragment) {
        int[] result = null;
        int at = -1;
        Matcher modern = RENDERTARGETS.matcher(fragment);
        while (modern.find()) {
            List<Integer> targets = new ArrayList<>();
            for (String part : modern.group(1).split(",")) {
                if (!part.isBlank()) {
                    targets.add(Integer.parseInt(part.strip()));
                }
            }
            result = targets.stream().mapToInt(Integer::intValue).toArray();
            at = modern.start();
        }
        Matcher legacy = DRAWBUFFERS.matcher(fragment);
        while (legacy.find()) {
            if (legacy.start() > at) {
                result = legacy.group(1).chars().map(c -> c - '0').toArray();
                at = legacy.start();
            }
        }
        return result;
    }

    private static void collectConsts(String source, Map<String, String> macros, Map<String, Const> out) {
        Matcher matcher = CONST.matcher(source);
        while (matcher.find()) {
            String value = matcher.group(3).strip();
            String expanded = macros.get(value);
            if (expanded != null && !expanded.isEmpty()) {
                value = expanded;
            }
            out.put(matcher.group(2), new Const(matcher.group(1), value));
        }
    }

    /** Colour targets written by the fragment shader, or null if it declares none. */
    @Nullable
    public int[] renderTargets() {
        return renderTargets == null ? null : renderTargets.clone();
    }

    public Map<String, Const> consts() {
        return consts;
    }

    /**
     * Index of a colour-target name ({@code colortex0}..{@code colortex15}, or a legacy name), or -1.
     */
    public static int targetIndex(String name) {
        if (name.startsWith("colortex")) {
            try {
                int index = Integer.parseInt(name.substring("colortex".length()));
                return index >= 0 && index < 16 ? index : -1;
            } catch (NumberFormatException e) {
                return -1;
            }
        }
        for (int i = 0; i < LEGACY_TARGETS.length; i++) {
            if (LEGACY_TARGETS[i].equals(name)) {
                return i;
            }
        }
        return -1;
    }
}
