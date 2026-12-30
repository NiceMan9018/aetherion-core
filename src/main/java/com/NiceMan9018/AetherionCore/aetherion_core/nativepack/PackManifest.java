package com.NiceMan9018.AetherionCore.aetherion_core.nativepack;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonParseException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import javax.annotation.Nullable;

/**
 * What {@code aetherion.pack.json} says: the pack's modes and options, the textures it draws into, its shadow
 * cascades, the programs geometry is drawn with, the passes that follow, and the names it gives to blocks and mobs. The
 * engine declares everything named here in GLSL itself, so shader files contain no layout, no texture unit and no
 * uniform declaration. Parsing knows nothing of OpenGL or of the game.
 *
 * <p>Version {@value #FORMAT}.
 */
public record PackManifest(String name, List<Mode> modes, List<Option> options, Map<String, Target> targets, Shadows shadows,
                           Map<String, Geometry> geometry, List<Pass> passes, Map<String, List<String>> materials,
                           Map<String, List<String>> mobs, SunTilt sunTilt, Set<String> replaces, boolean jitter) {
    /** Goes up with everything new a pack can ask for, so that an older Aetherion says so instead of failing somewhere in GLSL. 2: mobs. */
    public static final int FORMAT = 2;

    /** The pack is made for a later version of Aetherion. */
    public static final class NewerFormat extends IllegalArgumentException {
        NewerFormat(int format) {
            super(PackFiles.MANIFEST + ": format " + format + ", this version of Aetherion reads up to " + FORMAT);
        }

        /** Whether that is why a pack did not load. */
        public static boolean isCause(Throwable error) {
            for (Throwable t = error; t != null; t = t.getCause()) {
                if (t instanceof NewerFormat) {
                    return true;
                }
            }
            return false;
        }
    }

    /**
     * Material ids are stored in one byte; 0 is any block without a name, {@value #ENTITY_MATERIAL} what is no block,
     * {@value #HAND_MATERIAL} the first-person hand.
     */
    public static final int MAX_MATERIALS = 253;
    static final int ENTITY_MATERIAL = 254;
    static final int HAND_MATERIAL = 255;
    public static final int MAX_CASCADES = 4;
    /** Targets drawn into at once: as many as every graphics card can. */
    private static final int MAX_OUTPUTS = 8;

    /** One way to use the pack, shown as a pack of its own. {@code defines} override option defaults too. */
    public record Mode(String id, String name, Map<String, String> defines) {
    }

    /**
     * A value the player may change; its name and value become a {@code #define}.
     *
     * @param label   what the player reads instead of the name
     * @param comment explains it, or empty
     * @param page    the page of the settings screen it is on
     * @param labels  what the player reads for each value; empty: the values themselves
     * @param slider  for values in an order
     */
    public record Option(String name, String defaultValue, List<String> values, String label, String comment, String page,
                         List<String> labels, boolean slider) {
        /** Only on and off. */
        public boolean toggle() {
            return values.size() == 2 && labels.isEmpty() && values.contains("0") && values.contains("1");
        }

        public String labelOf(String value) {
            int at = values.indexOf(value);
            return at >= 0 && at < labels.size() ? labels.get(at) : value;
        }
    }

    /**
     * A texture the pack draws into.
     *
     * @param scale of the screen's size
     * @param width  in texels, with {@code height}, for a table that has nothing to do with the screen; 0: by scale
     * @param depth  layers of a table with three dimensions; 0: it has two
     * @param repeat goes on from the start beyond its edges
     * @param mips   smaller versions are made after every pass that draws into it
     * @param keep   keeps last frame's picture: read it as {@code <name>Previous}
     * @param clear  what every pixel starts the frame with, four numbers; empty: whatever was there
     */
    public record Target(String name, String format, float scale, int width, int height, int depth, boolean linear, boolean repeat,
                         boolean mips, boolean keep, List<Float> clear) {
        boolean fullSize() {
            return width == 0 && scale == 1.0F;
        }

        /** Its size does not depend on the screen's. */
        boolean table() {
            return width > 0;
        }
    }

    /**
     * A shadow map around the camera.
     *
     * @param radius   in blocks, at most the view distance
     * @param every    1: drawn every frame; more: at most once in this many frames, and only when the light, the
     *                 camera or the terrain has changed enough to see
     * @param entities whether mobs, items and chests are drawn into it
     * @param condition as for a pass
     */
    public record Cascade(float radius, int every, boolean entities, String condition) {
    }

    /**
     * @param size       of each cascade's map in texels, both ways
     * @param sizeOption the option that says so instead, or null
     */
    public record Shadows(int size, List<Cascade> cascades, @Nullable String sizeOption) {
        /** As the player has chosen: only the cascades whose condition holds. */
        Shadows with(Map<String, String> defines) {
            int chosen = sizeOption == null ? size : Integer.parseInt(defines.get(sizeOption));
            return new Shadows(chosen, cascades.stream()
                    .filter(cascade -> holds(cascade.condition, defines, "shadows.cascades")).toList(), null);
        }
    }

    /**
     * @param degrees by which the sun's path leans from right overhead
     * @param option  the option that says so instead, or null
     */
    public record SunTilt(float degrees, @Nullable String option) {
        /** As the player has chosen. */
        float with(Map<String, String> defines) {
            return option == null ? degrees : Float.parseFloat(defines.get(option));
        }
    }

    /** The shaders of one kind of draw; key {@code opaque}, {@code forward} or {@code shadow}, or {@code <stage>.<kind>}. */
    public record Geometry(String vertex, String fragment, List<String> inputs, List<String> outputs, Map<String, String> defines) {
    }

    /**
     * When a pass runs. The worlds behind portals are drawn like the player's: {@link #START} to {@link #AIR} run for
     * each of them, before {@link #LIGHTING} of the player's world.
     */
    public enum Stage {
        /** Once, before the pack's first frame: noise and other tables that stay as they are. */
        SETUP,
        /** Before a world is drawn. Its results are there until the next world starts. */
        START,
        /** After everything solid, before water, clouds and weather. */
        LIGHTING,
        /** After water, clouds and weather too: light in the air. */
        AIR,
        /** Once for the whole picture, with the player's world and those behind portals. */
        FINISH
    }

    /** What happens to the picture that is there already. */
    public enum Blend { NONE, ADD }

    /**
     * A picture computed from others: a fragment shader over the whole of its outputs.
     *
     * @param perWorld for the stage {@link Stage#FINISH}: runs once for each world on the screen, over its pixels only,
     *                 with its {@code frame}, depth and shadows
     */
    public record Pass(String name, Stage stage, String fragment, List<String> inputs, List<String> outputs,
                       Map<String, String> defines, @Nullable String condition, Blend blend, boolean perWorld) {
    }

    static PackManifest parse(String json, Consumer<String> warnings) {
        JsonObject root;
        try {
            root = JsonParser.parseString(json).getAsJsonObject();
        } catch (JsonParseException | IllegalStateException e) {
            throw new IllegalArgumentException(PackFiles.MANIFEST + ": " + e.getMessage(), e);
        }
        Reader reader = new Reader(root, "");
        int format = (int) reader.number("format", 0);
        if (format > FORMAT) {
            throw new NewerFormat(format);
        }
        if (format < 1) {
            throw new IllegalArgumentException(PackFiles.MANIFEST + ": format " + format + " does not exist");
        }
        if (format < 2 && root.has("mobs")) {
            warnings.accept(PackFiles.MANIFEST + ": mobs need format 2, or an older Aetherion does not know that it cannot read them");
        }
        String name = reader.text("name", null);

        List<Mode> modes = new ArrayList<>();
        reader.each("modes", (id, mode) -> modes.add(new Mode(id, mode.text("name", id), mode.strings("defines"))));
        if (modes.isEmpty()) {
            modes.add(new Mode("default", name, Map.of()));
        }

        List<Option> options = new ArrayList<>();
        reader.each("options", (id, option) -> {
            List<String> values = option.list("values");
            String value = option.scalar("default", values.isEmpty() ? null : values.get(0));
            if (!values.contains(value)) {
                throw option.error("default " + value + " is not one of its values");
            }
            List<String> labels = option.list("labels");
            if (!labels.isEmpty() && labels.size() != values.size()) {
                throw option.error("labels has " + labels.size() + " entries for " + values.size() + " values");
            }
            options.add(new Option(id, value, values, option.text("label", id), option.text("comment", ""), option.text("page", ""),
                    labels, option.flag("slider")));
        });

        Map<String, Target> targets = new LinkedHashMap<>();
        reader.each("targets", (id, target) -> {
            if (RESERVED.contains(id)) {
                throw target.error("is a name the engine uses itself");
            }
            float scale = (float) target.number("scale", 1.0);
            if (!(scale > 0.0F && scale <= 1.0F)) {
                throw target.error("scale has to be above 0 and at most 1");
            }
            List<String> size = target.list("size");
            int width = 0;
            int height = 0;
            int depth = 0;
            if (!size.isEmpty()) {
                try {
                    width = Integer.parseInt(size.get(0));
                    height = Integer.parseInt(size.get(1));
                    depth = size.size() > 2 ? Integer.parseInt(size.get(2)) : 0;
                } catch (NumberFormatException | IndexOutOfBoundsException e) {
                    throw target.error("size has to be two or three whole numbers");
                }
                if (width < 1 || height < 1 || width > 4096 || height > 4096) {
                    throw target.error("size has to be from 1 to 4096");
                }
                if (size.size() > 2 && (depth < 1 || Math.max(width, Math.max(height, depth)) > 256)) {
                    throw target.error("size has to be from 1 to 256 in three dimensions");
                }
            }
            List<Float> clear = new ArrayList<>();
            for (String number : target.list("clear")) {
                try {
                    clear.add(Float.parseFloat(number));
                } catch (NumberFormatException e) {
                    throw target.error("clear has to be four numbers");
                }
            }
            if (!clear.isEmpty() && clear.size() != 4) {
                throw target.error("clear has to be four numbers");
            }
            String wrap = target.text("wrap", "clamp");
            if (!wrap.equals("clamp") && !wrap.equals("repeat")) {
                throw target.error("wrap has to be clamp or repeat");
            }
            boolean keep = target.flag("keep");
            if (depth > 0 && (keep || !clear.isEmpty())) {
                throw target.error("cannot have keep or clear with three dimensions");
            }
            targets.put(id, new Target(id, target.text("format", null), scale, width, height, depth,
                    !target.text("filter", "linear").equals("nearest"), wrap.equals("repeat"), target.flag("mips"), keep, clear));
        });

        List<Cascade> cascades = new ArrayList<>();
        Reader shadows = reader.object("shadows");
        int shadowSize = 0;
        String sizeOption = null;
        if (shadows != null) {
            String size = shadows.text("size", "2048");
            Option option = options.stream().filter(o -> o.name.equals(size)).findFirst().orElse(null);
            for (String one : option != null ? option.values : List.of(size)) {
                try {
                    shadowSize = Integer.parseInt(one);
                } catch (NumberFormatException e) {
                    throw shadows.error("size " + one + " is neither a whole number nor an option with such values");
                }
                if (shadowSize < 128 || shadowSize > 8192) {
                    throw shadows.error("size has to be from 128 to 8192");
                }
            }
            sizeOption = option != null ? size : null;
            for (JsonElement element : shadows.array("cascades")) {
                Reader cascade = new Reader(element.getAsJsonObject(), "shadows.cascades[" + cascades.size() + "]");
                cascades.add(new Cascade((float) Math.max(1.0, cascade.number("radius", 64)),
                        Math.max(1, (int) cascade.number("every", 1)), cascade.flag("entities"), cascade.scalar("if", "")));
            }
            if (cascades.size() > MAX_CASCADES) {
                throw shadows.error("has more than " + MAX_CASCADES + " cascades");
            }
        }

        Map<String, Geometry> geometry = new LinkedHashMap<>();
        reader.each("geometry", (key, program) -> geometry.put(key, new Geometry(program.text("vertex", null),
                program.text("fragment", null), program.list("inputs"), program.list("outputs"), program.strings("defines"))));

        List<Pass> passes = new ArrayList<>();
        for (JsonElement element : reader.array("passes")) {
            Reader pass = new Reader(element.getAsJsonObject(), "passes[" + passes.size() + "]");
            String stage = pass.text("stage", null);
            Stage at;
            try {
                at = Stage.valueOf(stage.toUpperCase(java.util.Locale.ROOT));
            } catch (IllegalArgumentException e) {
                throw pass.error("stage " + stage + " is not setup, start, lighting, air or finish");
            }
            Blend blend;
            try {
                blend = Blend.valueOf(pass.text("blend", "none").toUpperCase(java.util.Locale.ROOT));
            } catch (IllegalArgumentException e) {
                throw pass.error("blend has to be none or add");
            }
            passes.add(new Pass(pass.text("name", null), at, pass.text("fragment", null), pass.list("inputs"),
                    pass.list("outputs"), pass.strings("defines"), pass.scalar("if", ""), blend, pass.flag("perWorld")));
        }

        Map<String, List<String>> materials = new LinkedHashMap<>();
        Reader names = reader.object("materials");
        if (names != null) {
            for (String id : names.json.keySet()) {
                materials.put(id, names.list(id));
            }
            if (materials.size() > MAX_MATERIALS) {
                throw names.error("has more than " + MAX_MATERIALS + " materials");
            }
        }
        Map<String, List<String>> mobs = new LinkedHashMap<>();
        Reader kinds = reader.object("mobs");
        if (kinds != null) {
            for (String id : kinds.json.keySet()) {
                mobs.put(id, kinds.list(id));
            }
        }
        for (String key : root.keySet()) {
            if (!KNOWN.contains(key)) {
                warnings.accept(PackFiles.MANIFEST + ": '" + key + "' is not known");
            }
        }
        String tilt = reader.text("sunTilt", "0");
        Option tiltOption = options.stream().filter(o -> o.name.equals(tilt)).findFirst().orElse(null);
        float degrees = 0.0F;
        for (String one : tiltOption != null ? tiltOption.values : List.of(tilt)) {
            try {
                degrees = Float.parseFloat(one);
            } catch (NumberFormatException e) {
                throw reader.error("sunTilt " + one + " is neither a number nor an option with such values");
            }
            if (!(Math.abs(degrees) < 90.0F)) {
                throw reader.error("sunTilt has to be between -90 and 90");
            }
        }
        PackManifest manifest = new PackManifest(name, List.copyOf(modes), List.copyOf(options), Collections.unmodifiableMap(targets),
                new Shadows(shadowSize, List.copyOf(cascades), sizeOption), Collections.unmodifiableMap(geometry), List.copyOf(passes),
                Collections.unmodifiableMap(materials), Collections.unmodifiableMap(mobs), new SunTilt(degrees, tiltOption != null ? tilt : null), Set.copyOf(reader.list("replaces")),
                reader.flag("jitter"));
        manifest.check();
        return manifest;
    }

    private static final Set<String> KNOWN = Set.of("format", "name", "authors", "description", "modes", "options", "targets",
            "shadows", "geometry", "passes", "materials", "mobs", "sunTilt", "replaces", "jitter");
    /** Parts of the game's own picture a pack may switch off to draw them itself. */
    public static final String SKY = "sky";
    public static final String CLOUDS = "clouds";
    private static final Set<String> REPLACEABLE = Set.of(SKY, CLOUDS);
    /** The condition of a lighting pass of the player's world that runs only where a portal shows another one. */
    static final String PORTALS = "portals";
    /** Pictures the engine provides: the depth of the world, the same without water, the cascades, the screen, the block atlas. */
    public static final String DEPTH = "depth";
    public static final String SOLID_DEPTH = "solidDepth";
    public static final String SHADOWS = "shadows";
    public static final String SCREEN = "screen";
    static final Set<String> RESERVED = Set.of(DEPTH, SOLID_DEPTH, SHADOWS, SCREEN, "atlas", "lightmap");
    static final String PREVIOUS = "Previous";

    /** Names that do not exist are reported here with the place they are used at, not by the GLSL compiler. */
    private void check() {
        for (String part : replaces) {
            if (!REPLACEABLE.contains(part)) {
                throw new IllegalArgumentException(PackFiles.MANIFEST + ": replaces has " + part + ", which is not one of " + REPLACEABLE);
            }
        }
        geometry.forEach((key, program) -> {
            checkNames("geometry." + key + ".inputs", program.inputs, false);
            checkNames("geometry." + key + ".outputs", program.outputs, true);
        });
        long started = targets.values().stream().filter(target -> target.fullSize() && !target.clear.isEmpty()).count();
        if (started > MAX_OUTPUTS) {
            throw new IllegalArgumentException(PackFiles.MANIFEST + ": " + started + " targets of the screen's size have clear, " + MAX_OUTPUTS + " may");
        }
        for (Pass pass : passes) {
            checkNames("pass " + pass.name + ": inputs", pass.inputs, false);
            checkNames("pass " + pass.name + ": outputs", pass.outputs, true);
            if (pass.outputs.isEmpty()) {
                throw new IllegalArgumentException("pass " + pass.name + " has no outputs");
            }
            boolean portals = PORTALS.equals(pass.condition);
            if (portals && pass.stage != Stage.LIGHTING) {
                throw new IllegalArgumentException("pass " + pass.name + " has the condition " + PORTALS + ", which is for the stage lighting");
            }
            if (pass.perWorld && pass.stage != Stage.FINISH) {
                throw new IllegalArgumentException("pass " + pass.name + " has perWorld, which is for the stage finish; those before run for each world anyway");
            }
            boolean screen = pass.outputs.contains(SCREEN);
            if ((portals || pass.perWorld && !screen) && !pass.outputs.stream().allMatch(output -> targets.containsKey(output) && targets.get(output).fullSize())) {
                throw new IllegalArgumentException("pass " + pass.name + " draws over some pixels only: its outputs need the screen's size");
            }
            if (screen && pass.inputs.contains(DEPTH)) {
                throw new IllegalArgumentException("pass " + pass.name + " draws onto the screen, whose depth it cannot read meanwhile: draw into a target first");
            }
            for (String output : pass.outputs) {
                if (pass.inputs.contains(output)) {
                    throw new IllegalArgumentException("pass " + pass.name + " reads " + output + " while drawing into it");
                }
                Target target = targets.get(output);
                if (pass.stage == Stage.SETUP && (target == null || !target.table() || !target.clear.isEmpty())) {
                    throw new IllegalArgumentException("pass " + pass.name + " runs once: " + output + " needs a size, and no clear");
                }
                if (target != null && target.depth > 0 && (pass.outputs.size() > 1 || pass.stage != Stage.SETUP)) {
                    throw new IllegalArgumentException("pass " + pass.name + ": " + output
                            + " has three dimensions, which only a setup pass can draw into, and nothing else with it");
                }
            }
        }
    }

    private void checkNames(String where, List<String> names, boolean output) {
        for (String name : names) {
            boolean known = targets.containsKey(name) || output && name.equals(SCREEN)
                    || !output && (name.equals(DEPTH) || name.equals(SOLID_DEPTH) || name.equals(SHADOWS)
                    || name.endsWith(PREVIOUS) && targets.containsKey(name.substring(0, name.length() - PREVIOUS.length()))
                    && targets.get(name.substring(0, name.length() - PREVIOUS.length())).keep());
            if (!known) {
                throw new IllegalArgumentException(where + ": there is no " + name);
            }
        }
    }

    /** Whether a condition holds: {@code NAME}, or {@code !NAME} for the opposite; 0 is no, every other value yes. */
    static boolean holds(@Nullable String condition, Map<String, String> defines, String where) {
        if (condition == null || condition.isEmpty()) {
            return true;
        }
        boolean negated = condition.startsWith("!");
        String value = defines.get(negated ? condition.substring(1) : condition);
        if (value == null) {
            throw new IllegalArgumentException(where + ": there is no option " + condition);
        }
        return value.equals("0") == negated;
    }

    private interface Entry {
        void accept(String key, Reader value);
    }

    /** A JSON object that names its place in every complaint. */
    private record Reader(JsonObject json, String path) {
        IllegalArgumentException error(String message) {
            return new IllegalArgumentException(PackFiles.MANIFEST + ": " + path + " " + message);
        }

        private String at(String key) {
            return path.isEmpty() ? key : path + "." + key;
        }

        /** @param missing used when the key is missing; null: it has to be there */
        String text(String key, @Nullable String missing) {
            String value = scalar(key, missing);
            if (value == null) {
                throw new IllegalArgumentException(PackFiles.MANIFEST + ": " + at(key) + " is missing");
            }
            return value;
        }

        @Nullable
        String scalar(String key, @Nullable String missing) {
            JsonElement value = json.get(key);
            if (value == null) {
                return missing;
            }
            if (!value.isJsonPrimitive()) {
                throw new IllegalArgumentException(PackFiles.MANIFEST + ": " + at(key) + " has to be a single value");
            }
            return asDefine(value);
        }

        /** {@code true} and {@code false} become 1 and 0, which GLSL's {@code #if} understands. */
        private static String asDefine(JsonElement value) {
            var primitive = value.getAsJsonPrimitive();
            return primitive.isBoolean() ? primitive.getAsBoolean() ? "1" : "0" : primitive.getAsString();
        }

        double number(String key, double missing) {
            JsonElement value = json.get(key);
            try {
                return value == null ? missing : value.getAsDouble();
            } catch (RuntimeException e) {
                throw new IllegalArgumentException(PackFiles.MANIFEST + ": " + at(key) + " has to be a number");
            }
        }

        boolean flag(String key) {
            return "1".equals(scalar(key, "0"));
        }

        List<String> list(String key) {
            List<String> out = new ArrayList<>();
            for (JsonElement element : array(key)) {
                out.add(asDefine(element));
            }
            return List.copyOf(out);
        }

        JsonArray array(String key) {
            JsonElement value = json.get(key);
            if (value == null) {
                return new JsonArray();
            }
            if (!value.isJsonArray()) {
                throw new IllegalArgumentException(PackFiles.MANIFEST + ": " + at(key) + " has to be a list");
            }
            return value.getAsJsonArray();
        }

        @Nullable
        Reader object(String key) {
            JsonElement value = json.get(key);
            if (value == null) {
                return null;
            }
            if (!value.isJsonObject()) {
                throw new IllegalArgumentException(PackFiles.MANIFEST + ": " + at(key) + " has to be an object");
            }
            return new Reader(value.getAsJsonObject(), at(key));
        }

        Map<String, String> strings(String key) {
            Reader object = object(key);
            Map<String, String> out = new LinkedHashMap<>();
            if (object != null) {
                for (String name : object.json.keySet()) {
                    out.put(name, object.text(name, null));
                }
            }
            return Collections.unmodifiableMap(out);
        }

        void each(String key, Entry entry) {
            Reader object = object(key);
            if (object != null) {
                for (String name : object.json.keySet()) {
                    if (!name.matches("[A-Za-z][A-Za-z0-9_.]*")) {
                        throw object.error("has the name '" + name + "', which GLSL could not use");
                    }
                    entry.accept(name, object.object(name));
                }
            }
        }
    }
}
