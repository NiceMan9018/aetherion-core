package com.NiceMan9018.AetherionCore.aetherion_core.shader.uniform;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.ToIntFunction;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import javax.annotation.Nullable;

/**
 * A pack's custom uniforms (Phase 4b.4): {@code uniform.<type>.<name> = <expression>} lines become
 * GLSL uniforms, {@code variable.<type>.<name> = ...} lines are helpers other expressions use.
 * Types: {@code bool int float vec2 vec3 vec4}. Definitions are evaluated in dependency order, so
 * the order in the file (which {@code java.util.Properties} loses) does not matter. A definition
 * that fails to parse, or is part of a cycle, is dropped with a warning; what depends on it too.
 * One instance per pipeline and context, because {@code smooth()} keeps state. No GL.
 */
public final class CustomUniforms {
    private static final Pattern KEY = Pattern.compile("^(uniform|variable)\\.(bool|int|float|vec2|vec3|vec4)\\.(\\w+)$");
    /** Biome precipitation constants of the expression language. */
    private static final Map<String, Integer> PRECIPITATION = Map.of("PPT_NONE", 0, "PPT_RAIN", 1, "PPT_SNOW", 2);

    /** The {@code CAT_*} constants {@code biome_category} is compared with; a constant's value is its place. */
    public static final List<String> CATEGORIES = List.of("NONE", "TAIGA", "EXTREME_HILLS", "JUNGLE", "MESA", "PLAINS", "SAVANNA",
            "ICY", "THE_END", "BEACH", "FOREST", "OCEAN", "DESERT", "RIVER", "SWAMP", "MUSHROOM", "NETHER", "MOUNTAIN", "UNDERGROUND");

    private record Definition(boolean uniform, String type, String name, String expression) {
        int size() {
            return switch (type) {
                case "vec2" -> 2;
                case "vec3" -> 3;
                case "vec4" -> 4;
                default -> 1;
            };
        }
    }

    private record Compiled(Definition definition, UniformExpression.Node node, double[] value) {
    }

    private final UniformValues values;
    private final List<Compiled> order = new ArrayList<>();
    private final Map<String, Compiled> byName = new HashMap<>();
    private final List<String> warnings = new ArrayList<>();

    /**
     * @param properties  the pack's {@code shaders.properties} (already preprocessed)
     * @param values      the context's built-in values, read by name in expressions
     * @param biomeIds    id of a {@code BIOME_*} constant's biome, or -1 if there is none
     */
    public CustomUniforms(Map<String, String> properties, UniformValues values, ToIntFunction<String> biomeIds) {
        this.values = values;
        Map<String, Definition> definitions = new LinkedHashMap<>();
        for (Map.Entry<String, String> entry : properties.entrySet()) {
            Matcher m = KEY.matcher(entry.getKey());
            if (m.matches()) {
                definitions.put(m.group(3), new Definition(m.group(1).equals("uniform"), m.group(2), m.group(3),
                        entry.getValue()));
            }
        }
        Set<String> done = new HashSet<>();
        Set<String> failed = new HashSet<>();
        for (String name : definitions.keySet()) {
            compile(name, definitions, done, failed, new HashSet<>(), biomeIds);
        }
    }

    private boolean compile(String name, Map<String, Definition> definitions, Set<String> done, Set<String> failed,
                            Set<String> visiting, ToIntFunction<String> biomeIds) {
        if (done.contains(name)) {
            return true;
        }
        if (failed.contains(name)) {
            return false;
        }
        Definition definition = definitions.get(name);
        if (!visiting.add(name)) {
            warnings.add(kind(definition) + " " + name + " depends on itself; dropped");
            failed.add(name);
            return false;
        }
        for (String reference : UniformExpression.identifiers(definition.expression())) {
            if (definitions.containsKey(reference) && !reference.equals(name)
                    && !compile(reference, definitions, done, failed, visiting, biomeIds)) {
                warnings.add(kind(definition) + " " + name + " uses " + reference + ", which failed; dropped");
                failed.add(name);
                visiting.remove(name);
                return false;
            }
        }
        visiting.remove(name);
        try {
            UniformExpression.Node node = UniformExpression.parse(definition.expression(), n -> resolve(n, biomeIds));
            if (node.size() != definition.size()) {
                throw new UniformExpression.ParseException("is " + node.size() + " components, declared "
                        + definition.type());
            }
            Compiled compiled = new Compiled(definition, node, new double[definition.size()]);
            order.add(compiled);
            byName.put(name, compiled);
            done.add(name);
            return true;
        } catch (UniformExpression.ParseException e) {
            warnings.add(kind(definition) + " " + name + ": " + e.getMessage() + " (" + definition.expression() + ")");
            failed.add(name);
            return false;
        }
    }

    private static String kind(Definition definition) {
        return (definition.uniform() ? "uniform." : "variable.") + definition.type();
    }

    @Nullable
    private UniformExpression.Node resolve(String name, ToIntFunction<String> biomeIds) {
        Compiled custom = byName.get(name);
        if (custom != null) {
            double[] slot = custom.value();
            return new UniformExpression.Node() {
                @Override
                public int size() {
                    return slot.length;
                }

                @Override
                public double[] eval(UniformExpression.Frame frame) {
                    return slot;
                }
            };
        }
        BuiltinUniforms.Builtin builtin = BuiltinUniforms.get(name);
        if (builtin != null) {
            double[] out = new double[builtin.size()];
            return new UniformExpression.Node() {
                @Override
                public int size() {
                    return builtin.size();
                }

                @Override
                public double[] eval(UniformExpression.Frame frame) {
                    return builtin.readInto(values, out);
                }
            };
        }
        Integer precipitation = PRECIPITATION.get(name);
        if (precipitation != null) {
            return UniformExpression.constant(precipitation);
        }
        if (name.startsWith("CAT_") && CATEGORIES.contains(name.substring(4))) {
            return UniformExpression.constant(CATEGORIES.indexOf(name.substring(4)));
        }
        if (name.startsWith("BIOME_")) {
            // Unknown biome (another version's, or a mod's that is absent): -1 never matches.
            return UniformExpression.constant(biomeIds.applyAsInt(name));
        }
        return null;
    }

    /** Evaluates every definition in dependency order. */
    public void update() {
        UniformExpression.Frame frame = () -> values.frameTime;
        for (Compiled compiled : order) {
            double[] result = compiled.node().eval(frame);
            double[] slot = compiled.value();
            for (int i = 0; i < slot.length; i++) {
                double v = result[i];
                slot[i] = switch (compiled.definition().type()) {
                    case "int" -> (double) (long) v;
                    case "bool" -> v != 0.0 ? 1 : 0;
                    default -> v;
                };
            }
        }
    }

    /** The current value of a {@code uniform.*} definition (variables are not exposed), or null. */
    @Nullable
    public double[] uniform(String name) {
        Compiled compiled = byName.get(name);
        return compiled != null && compiled.definition().uniform() ? compiled.value() : null;
    }

    /** Whether {@code name} is a {@code uniform.*} of type int or bool. */
    public boolean isInteger(String name) {
        Compiled compiled = byName.get(name);
        return compiled != null && (compiled.definition().type().equals("int") || compiled.definition().type().equals("bool"));
    }

    public int count() {
        return (int) order.stream().filter(c -> c.definition().uniform()).count();
    }

    public List<String> warnings() {
        return warnings;
    }

    /** {@code BIOME_PLAINS} for {@code minecraft:plains}; other namespaces keep theirs. */
    public static String biomeConstant(String namespace, String path) {
        String name = namespace.equals("minecraft") ? path : namespace + "_" + path;
        return "BIOME_" + name.toUpperCase(Locale.ROOT).replace('/', '_').replace('.', '_');
    }
}
