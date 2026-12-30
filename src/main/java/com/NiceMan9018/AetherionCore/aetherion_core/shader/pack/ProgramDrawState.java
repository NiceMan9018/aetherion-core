package com.NiceMan9018.AetherionCore.aetherion_core.shader.pack;

import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import javax.annotation.Nullable;

/**
 * A geometry program's draw state from {@code shaders.properties} (Phase 4b.5c):
 * <ul>
 *   <li>{@code blend.<program>=off} or {@code =<srcRGB> <dstRGB> <srcAlpha> <dstAlpha>} (GL factor
 *       names without {@code GL_}) replaces the blending of the render type being drawn;</li>
 *   <li>{@code blend.<program>.colortexN=off} turns blending off for that target only (packs keep
 *       ids and normals exact in translucent draws this way);</li>
 *   <li>{@code blend.<program>.colortexN=<four factors>} blends that target its own way (Photon);</li>
 *   <li>{@code alphaTest.<program>=off|false} or {@code =GREATER <ref>} sets {@code alphaTestRef}.</li>
 * </ul>
 *
 * Without a {@code blend.*} line, shadow programs do not blend and {@code gbuffers_spidereyes} adds.
 *
 * @param blend         null = keep the render type's blending; else {@link #OFF} or four GL factors
 * @param offTargets    colortex numbers with blending off
 * @param targetBlends  colortex number to its own four GL factors
 * @param alphaTestRef  null = the default (0.1); 0 when the test is off
 */
public record ProgramDrawState(@Nullable int[] blend, Set<Integer> offTargets, Map<Integer, int[]> targetBlends,
                               @Nullable Float alphaTestRef) {
    public static final int[] OFF = new int[0];
    public static final ProgramDrawState DEFAULT = new ProgramDrawState(null, Set.of(), Map.of(), null);

    private static final Map<String, Integer> FACTORS = Map.ofEntries(
            Map.entry("ZERO", 0), Map.entry("ONE", 1),
            Map.entry("SRC_COLOR", 0x0300), Map.entry("ONE_MINUS_SRC_COLOR", 0x0301),
            Map.entry("SRC_ALPHA", 0x0302), Map.entry("ONE_MINUS_SRC_ALPHA", 0x0303),
            Map.entry("DST_ALPHA", 0x0304), Map.entry("ONE_MINUS_DST_ALPHA", 0x0305),
            Map.entry("DST_COLOR", 0x0306), Map.entry("ONE_MINUS_DST_COLOR", 0x0307),
            Map.entry("SRC_ALPHA_SATURATE", 0x0308),
            Map.entry("CONSTANT_COLOR", 0x8001), Map.entry("ONE_MINUS_CONSTANT_COLOR", 0x8002),
            Map.entry("CONSTANT_ALPHA", 0x8003), Map.entry("ONE_MINUS_CONSTANT_ALPHA", 0x8004));

    /** Blending a program has when the pack says nothing (IP.5, as Iris); null = the render type's. */
    @Nullable
    private static int[] defaultBlend(String program) {
        if (ProgramNames.stage(program) == ProgramNames.Stage.SHADOW || program.equals("dh_shadow")) {
            return OFF;
        }
        return program.equals("gbuffers_spidereyes") ? new int[]{0x0302, 1, 0, 1} : null; // SRC_ALPHA ONE ZERO ONE
    }

    /** True when drawing with it changes GL blend state. */
    public boolean changesBlend() {
        return blend != null || !offTargets.isEmpty() || !targetBlends.isEmpty();
    }

    public static ProgramDrawState of(PackProperties properties, String program, Consumer<String> warnings) {
        int[] blend = null;
        String value = properties.get("blend." + program);
        if (value != null) {
            blend = parseBlend(value);
            if (blend == null) {
                warnings.accept("blend." + program + ": cannot read '" + value + "'");
            }
        }
        if (blend == null) {
            blend = defaultBlend(program);
        }
        Set<Integer> off = new HashSet<>();
        Map<Integer, int[]> own = new HashMap<>();
        String prefix = "blend." + program + ".";
        for (Map.Entry<String, String> entry : properties.all().entrySet()) {
            if (!entry.getKey().startsWith(prefix)) {
                continue;
            }
            String buffer = entry.getKey().substring(prefix.length());
            int target = targetIndex(buffer);
            if (target < 0) {
                warnings.accept(entry.getKey() + ": unknown buffer");
            } else if (isOff(entry.getValue())) {
                off.add(target);
            } else {
                int[] factors = parseBlend(entry.getValue());
                if (factors == null) {
                    warnings.accept(entry.getKey() + ": cannot read '" + entry.getValue() + "'");
                } else {
                    own.put(target, factors);
                }
            }
        }
        Float alphaTestRef = null;
        String alpha = properties.get("alphaTest." + program);
        if (alpha != null) {
            alphaTestRef = parseAlphaTest(alpha);
            if (alphaTestRef == null) {
                warnings.accept("alphaTest." + program + ": cannot read '" + alpha + "'");
            }
        }
        if (blend == null && off.isEmpty() && own.isEmpty() && alphaTestRef == null) {
            return DEFAULT;
        }
        return new ProgramDrawState(blend, Collections.unmodifiableSet(off), Collections.unmodifiableMap(own), alphaTestRef);
    }

    @Nullable
    static int[] parseBlend(String value) {
        if (isOff(value)) {
            return OFF;
        }
        String[] parts = value.strip().split("\\s+");
        if (parts.length != 4) {
            return null;
        }
        int[] factors = new int[4];
        for (int i = 0; i < 4; i++) {
            Integer factor = FACTORS.get(parts[i].toUpperCase(Locale.ROOT));
            if (factor == null) {
                return null;
            }
            factors[i] = factor;
        }
        return factors;
    }

    @Nullable
    static Float parseAlphaTest(String value) {
        String text = value.strip();
        if (isOff(text)) {
            return 0.0F;
        }
        String[] parts = text.split("\\s+");
        if (parts.length != 2 || !parts[0].equalsIgnoreCase("GREATER")) {
            return null;
        }
        try {
            return Float.parseFloat(parts[1]);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static boolean isOff(String value) {
        String text = value.strip();
        return text.equalsIgnoreCase("off") || text.equalsIgnoreCase("false");
    }

    /** {@code colortexN} or a legacy name ({@code gcolor}, {@code gaux1}, ...) → N, else -1. */
    static int targetIndex(String buffer) {
        String[] legacy = {"gcolor", "gdepth", "gnormal", "composite", "gaux1", "gaux2", "gaux3", "gaux4"};
        for (int i = 0; i < legacy.length; i++) {
            if (legacy[i].equals(buffer)) {
                return i;
            }
        }
        if (buffer.startsWith("colortex")) {
            try {
                int index = Integer.parseInt(buffer.substring("colortex".length()));
                return index >= 0 && index < 16 ? index : -1;
            } catch (NumberFormatException e) {
                return -1;
            }
        }
        return -1;
    }
}
