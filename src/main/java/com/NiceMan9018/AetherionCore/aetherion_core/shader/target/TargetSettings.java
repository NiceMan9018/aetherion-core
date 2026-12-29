package com.NiceMan9018.AetherionCore.aetherion_core.shader.target;

import com.NiceMan9018.AetherionCore.aetherion_core.shader.pack.PackProperties;
import com.NiceMan9018.AetherionCore.aetherion_core.shader.pack.ProgramDirectives;
import com.NiceMan9018.AetherionCore.aetherion_core.shader.pack.ProgramNames;
import com.NiceMan9018.AetherionCore.aetherion_core.shader.pack.ProgramSet;
import com.NiceMan9018.AetherionCore.aetherion_core.shader.pack.ProgramSource;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import javax.annotation.Nullable;

/**
 * Pack-wide render-target settings for one program set, merged from every program's {@code const}
 * directives (a later program in pipeline order overrides an earlier one) and from
 * {@code shaders.properties} ({@code size.buffer.*}, {@code flip.*}). No GL: unit-testable.
 * <p>
 * Defaults: format RGBA8, cleared every frame, clear colour (1,1,1,1) for colortex1 and (0,0,0,0)
 * for the rest, no mipmaps, screen size. A colour target is only allocated if some program
 * mentions it (writes it or names its sampler).
 */
public final class TargetSettings {
    public static final int MAX_COLOR_TARGETS = 16;

    private static final Pattern VEC4 = Pattern.compile(
            "vec4\\s*\\(\\s*([^,()]+)(?:,\\s*([^,()]+),\\s*([^,()]+),\\s*([^,()]+))?\\s*\\)");
    private static final String[] LEGACY = {"gcolor", "gdepth", "gnormal", "composite", "gaux1", "gaux2", "gaux3",
            "gaux4"};

    /** One colour target. {@code scaleX/scaleY} are relative to the screen; {@code width/height} > 0 are absolute. */
    public static final class Color {
        public final int index;
        public boolean used;
        public TargetFormat format = TargetFormat.RGBA8;
        public boolean clear = true;
        public final float[] clearColor;
        /** Set by {@code colortexNClearColor}; without it colortex0 is cleared to the fog colour. */
        public boolean explicitClearColor;
        public boolean mipmap;
        public float scaleX = 1.0F;
        public float scaleY = 1.0F;
        public int width;
        public int height;

        Color(int index) {
            this.index = index;
            this.clearColor = index == 1 ? new float[]{1, 1, 1, 1} : new float[]{0, 0, 0, 0};
        }

        public int width(int screenWidth) {
            return width > 0 ? width : Math.max(1, Math.round(screenWidth * scaleX));
        }

        public int height(int screenHeight) {
            return height > 0 ? height : Math.max(1, Math.round(screenHeight * scaleY));
        }
    }

    private final Color[] colors = new Color[MAX_COLOR_TARGETS];
    private int noiseResolution = 256;
    /** program → target → flip after it (only where shaders.properties says so). */
    private final Map<String, Map<Integer, Boolean>> flips = new HashMap<>();
    private final List<String> warnings = new ArrayList<>();

    private TargetSettings() {
        for (int i = 0; i < MAX_COLOR_TARGETS; i++) {
            colors[i] = new Color(i);
        }
    }

    public static TargetSettings of(ProgramSet programs, PackProperties properties) {
        TargetSettings settings = new TargetSettings();
        for (ProgramSource program : programs.programs().values()) {
            settings.markUsed(program);
            for (Map.Entry<String, ProgramDirectives.Const> entry : program.directives().consts().entrySet()) {
                settings.applyConst(entry.getKey(), entry.getValue().value(), program.name());
            }
        }
        settings.colors[0].used = true; // always: it carries the scene and feeds the screen
        settings.applyProperties(properties, programs.folder());
        return settings;
    }

    private void markUsed(ProgramSource program) {
        int[] targets = program.directives().renderTargets();
        if (targets != null) {
            for (int target : targets) {
                if (target >= 0 && target < MAX_COLOR_TARGETS) {
                    colors[target].used = true;
                }
            }
        } else if (program.stage() != ProgramNames.Stage.GBUFFERS && program.stage() != ProgramNames.Stage.DISTANT_HORIZONS) {
            colors[0].used = true;
        }
        String text = program.fragment().text() + program.vertex().text();
        for (int i = 0; i < MAX_COLOR_TARGETS; i++) {
            if (!colors[i].used && (mentions(text, "colortex" + i) || i < LEGACY.length && mentions(text, LEGACY[i]))) {
                colors[i].used = true;
            }
        }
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

    private void applyConst(String name, String value, String program) {
        if (name.equals("noiseTextureResolution")) {
            Integer parsed = parseInt(value);
            if (parsed != null && parsed > 0 && parsed <= 4096) {
                noiseResolution = parsed;
            }
            return;
        }
        for (String suffix : new String[]{"Format", "ClearColor", "Clear", "MipmapEnabled"}) {
            if (!name.endsWith(suffix)) {
                continue;
            }
            int index = ProgramDirectives.targetIndex(name.substring(0, name.length() - suffix.length()));
            if (index < 0) {
                return;
            }
            Color color = colors[index];
            switch (suffix) {
                case "Format" -> {
                    TargetFormat format = TargetFormat.byName(value);
                    if (format == null) {
                        warnings.add(program + ": unknown format " + value + " for colortex" + index);
                    } else {
                        color.format = format;
                    }
                }
                case "Clear" -> color.clear = !value.equals("false");
                case "ClearColor" -> {
                    float[] parsed = parseVec4(value);
                    if (parsed == null) {
                        warnings.add(program + ": cannot read " + name + " = " + value);
                    } else {
                        System.arraycopy(parsed, 0, color.clearColor, 0, 4);
                        color.explicitClearColor = true;
                    }
                }
                case "MipmapEnabled" -> color.mipmap = value.equals("true");
                default -> {
                }
            }
            return;
        }
    }

    /**
     * Phase 6.3: {@code scale.<program> = <scale> [<offsetX> <offsetY>]}: a full-screen pass draws into
     * the viewport (offsetX·w, offsetY·h, scale·w, scale·h) of its target (Complementary: its bloom
     * at 0.4). {@code scale.world-1/<program>} applies to that folder and wins over the plain form.
     */
    public record Viewport(float scale, float offsetX, float offsetY) {
        public int x(int width) {
            return (int) (width * offsetX);
        }

        public int y(int height) {
            return (int) (height * offsetY);
        }

        public int width(int width) {
            return Math.max(1, (int) (width * scale));
        }

        public int height(int height) {
            return Math.max(1, (int) (height * scale));
        }
    }

    private final Map<String, Viewport> viewports = new HashMap<>();

    /** The pass's scaled viewport, or null for the whole target. */
    @Nullable
    public Viewport viewport(String program) {
        return viewports.get(program);
    }

    private void applyProperties(PackProperties properties, String folder) {
        Map<String, Map<Integer, Boolean>> folderFlips = new HashMap<>();
        Map<String, Viewport> folderViewports = new HashMap<>();
        for (Map.Entry<String, String> entry : properties.all().entrySet()) {
            String key = entry.getKey();
            if (key.startsWith("size.buffer.")) {
                int index = ProgramDirectives.targetIndex(key.substring("size.buffer.".length()));
                String[] parts = entry.getValue().trim().split("\\s+");
                if (index < 0 || parts.length != 2) {
                    warnings.add("cannot read " + key + "=" + entry.getValue());
                    continue;
                }
                Color color = colors[index];
                try {
                    if (parts[0].contains(".") || parts[1].contains(".")) {
                        color.scaleX = Float.parseFloat(parts[0]);
                        color.scaleY = Float.parseFloat(parts[1]);
                    } else {
                        color.width = Integer.parseInt(parts[0]);
                        color.height = Integer.parseInt(parts[1]);
                    }
                } catch (NumberFormatException e) {
                    warnings.add("cannot read " + key + "=" + entry.getValue());
                }
            } else if (key.startsWith("scale.")) {
                String program = key.substring("scale.".length());
                Map<String, Viewport> into = viewports;
                int slash = program.lastIndexOf('/');
                if (slash >= 0) {
                    if (!program.substring(0, slash).equals(folder)) {
                        continue;
                    }
                    program = program.substring(slash + 1);
                    into = folderViewports;
                }
                String[] parts = entry.getValue().trim().split("\\s+");
                try {
                    float scale = Float.parseFloat(parts[0]);
                    float offsetX = parts.length >= 3 ? Float.parseFloat(parts[1]) : 0.0F;
                    float offsetY = parts.length >= 3 ? Float.parseFloat(parts[2]) : 0.0F;
                    if (scale <= 0.0F || scale > 1.0F || parts.length == 2) {
                        warnings.add("cannot read " + key + "=" + entry.getValue());
                        continue;
                    }
                    into.put(program, new Viewport(scale, offsetX, offsetY));
                } catch (NumberFormatException e) {
                    warnings.add("cannot read " + key + "=" + entry.getValue());
                }
            } else if (key.startsWith("flip.")) {
                // flip.<program>.<buffer>=true|false
                String rest = key.substring("flip.".length());
                int dot = rest.lastIndexOf('.');
                if (dot <= 0) {
                    continue;
                }
                String program = rest.substring(0, dot);
                Map<String, Map<Integer, Boolean>> into = flips;
                int slash = program.lastIndexOf('/');
                if (slash >= 0) {
                    // flip.world-1/composite.colortex1: only for that folder, and it wins over the plain form.
                    if (!program.substring(0, slash).equals(folder)) {
                        continue;
                    }
                    program = program.substring(slash + 1);
                    into = folderFlips;
                }
                int index = ProgramDirectives.targetIndex(rest.substring(dot + 1));
                if (index >= 0) {
                    into.computeIfAbsent(program, p -> new HashMap<>()).put(index, entry.getValue().equals("true"));
                }
            }
        }
        folderFlips.forEach((program, targets) -> flips.computeIfAbsent(program, p -> new HashMap<>()).putAll(targets));
        viewports.putAll(folderViewports);
    }

    @Nullable
    static Integer parseInt(String value) {
        try {
            return (int) Double.parseDouble(value.trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    @Nullable
    static float[] parseVec4(String value) {
        Matcher matcher = VEC4.matcher(value.trim());
        if (!matcher.matches()) {
            return null;
        }
        try {
            float x = Float.parseFloat(strip(matcher.group(1)));
            if (matcher.group(2) == null) {
                return new float[]{x, x, x, x};
            }
            return new float[]{x, Float.parseFloat(strip(matcher.group(2))), Float.parseFloat(strip(matcher.group(3))),
                    Float.parseFloat(strip(matcher.group(4)))};
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static String strip(String number) {
        return number.trim().toLowerCase(Locale.ROOT).replaceAll("f$", "");
    }

    public Color color(int index) {
        return colors[index];
    }

    public int noiseResolution() {
        return noiseResolution;
    }

    /**
     * Whether {@code target} swaps read and write sides after {@code program}: the properties' choice
     * if given, otherwise exactly when the program wrote it.
     */
    public boolean flipsAfter(String program, int target, boolean written) {
        Map<Integer, Boolean> overrides = flips.get(program);
        Boolean override = overrides == null ? null : overrides.get(target);
        return override != null ? override : written;
    }

    /** Whether the properties change when {@code target} swaps sides, after any program. */
    public boolean hasFlipOverride(int target) {
        return flips.values().stream().anyMatch(overrides -> overrides.containsKey(target));
    }

    /**
     * The colour targets that earlier passes of {@code pass}'s stage swapped (final counts as after every
     * composite). There a {@code texture.<stage>.colortexN} image no longer replaces the target, as in Iris
     * (B18): Bliss reads blue noise as colortex6 until composite4 writes its bloom there.
     */
    public Set<Integer> writtenBefore(ProgramSet programs, String pass) {
        ProgramNames.Stage stage = ProgramNames.stage(pass);
        boolean last = stage == ProgramNames.Stage.FINAL;
        if (last) {
            stage = ProgramNames.Stage.COMPOSITE;
        }
        Set<Integer> written = new HashSet<>();
        if (stage != ProgramNames.Stage.PREPARE && stage != ProgramNames.Stage.DEFERRED
                && stage != ProgramNames.Stage.COMPOSITE) {
            return written;
        }
        for (ProgramSource program : programs.stage(stage)) {
            if (!last && passNumber(program.name()) >= passNumber(pass)) {
                continue;
            }
            int[] declared = program.directives().renderTargets();
            int[] drawn = declared != null ? declared : new int[]{0};
            for (int target = 0; target < MAX_COLOR_TARGETS; target++) {
                boolean writes = false;
                for (int d : drawn) {
                    writes |= d == target;
                }
                if (flipsAfter(program.name(), target, writes)) {
                    written.add(target);
                }
            }
        }
        return written;
    }

    /** {@code composite} is 0, {@code composite12} is 12. */
    private static int passNumber(String pass) {
        int end = pass.length();
        while (end > 0 && Character.isDigit(pass.charAt(end - 1))) {
            end--;
        }
        return end == pass.length() ? 0 : Integer.parseInt(pass.substring(end));
    }

    public List<String> warnings() {
        return warnings;
    }
}
