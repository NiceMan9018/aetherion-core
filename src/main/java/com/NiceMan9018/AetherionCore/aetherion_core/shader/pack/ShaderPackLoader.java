package com.NiceMan9018.AetherionCore.aetherion_core.shader.pack;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import javax.annotation.Nullable;

/**
 * Loads a pack in three passes:
 * <ol>
 *   <li>assemble every program as shipped, to learn which files the pack uses;</li>
 *   <li>discover options in those files, apply the saved values, read {@code shaders.properties}
 *       with the resulting macros;</li>
 *   <li>assemble every enabled program again with the option values applied, and read its
 *       directives from the preprocessed text.</li>
 * </ol>
 * A broken program (missing include, include cycle, no vertex shader) is left out with a warning;
 * the pack only fails to load if its files cannot be read at all. No GL calls: safe on any thread.
 */
public final class ShaderPackLoader {
    /** Folders the game maps by default, and the dimension each one is for. */
    private static final Map<String, String> STANDARD_FOLDERS = Map.of(
            "world0", "minecraft:overworld",
            "world-1", "minecraft:the_nether",
            "world1", "minecraft:the_end");

    private ShaderPackLoader() {
    }

    /**
     * @param savedOptions option values to apply (from {@code shaderpacks/<pack>.txt}); unknown ones
     *                     become warnings
     */
    public static ShaderPack load(Path path, PackEnvironment environment, Map<String, String> savedOptions)
            throws IOException {
        return load(path, environment, savedOptions, "en_us");
    }

    /** @param language the game's language code ("en_us", "de_de"), for the pack's menu texts */
    public static ShaderPack load(Path path, PackEnvironment environment, Map<String, String> savedOptions, String language)
            throws IOException {
        return load(path, environment, savedOptions, language, ConstOverrides.NONE);
    }

    /** @param overrides the player's limits on the pack's shadow constants (8.1) */
    public static ShaderPack load(Path path, PackEnvironment environment, Map<String, String> savedOptions, String language,
                                  ConstOverrides overrides) throws IOException {
        try (ShaderPackSource source = ShaderPackSource.open(path)) {
            return load(source, environment, savedOptions, language, overrides);
        }
    }

    public static ShaderPack load(ShaderPackSource source, PackEnvironment environment,
                                  Map<String, String> savedOptions) throws IOException {
        return load(source, environment, savedOptions, "en_us");
    }

    public static ShaderPack load(ShaderPackSource source, PackEnvironment environment,
                                  Map<String, String> savedOptions, String language) throws IOException {
        return load(source, environment, savedOptions, language, ConstOverrides.NONE);
    }

    public static ShaderPack load(ShaderPackSource source, PackEnvironment environment,
                                  Map<String, String> savedOptions, String language, ConstOverrides overrides) throws IOException {
        List<String> warnings = new ArrayList<>();

        // Dimension folders.
        Map<String, String> dimensions = new LinkedHashMap<>();
        Set<String> folders = new LinkedHashSet<>();
        folders.add("");
        String dimensionProperties = source.read("dimension.properties").orElse(null);
        if (dimensionProperties != null) {
            PackProperties mapping = PackProperties.parse(dimensionProperties, environment.defines(),
                    w -> warnings.add("dimension.properties: " + w));
            for (Map.Entry<String, String> entry : mapping.all().entrySet()) {
                if (!entry.getKey().startsWith("dimension.")) {
                    continue;
                }
                String folder = entry.getKey().substring("dimension.".length());
                folders.add(folder);
                for (String id : entry.getValue().split("\\s+")) {
                    if (!id.isEmpty()) {
                        dimensions.put(id.contains(":") || id.equals("*") ? id : "minecraft:" + id, folder);
                    }
                }
            }
        } else {
            for (Map.Entry<String, String> entry : STANDARD_FOLDERS.entrySet()) {
                dimensions.put(entry.getValue(), entry.getKey());
            }
        }
        folders.addAll(dimensions.values());
        folders.removeIf(folder -> !folder.isEmpty() && !hasAnyProgram(source, folder));
        dimensions.values().removeIf(folder -> !folders.contains(folder));

        // Pass 1: which files does the pack use?
        SourceAssembler discovery = new SourceAssembler(source, null);
        for (String folder : folders) {
            for (String name : ProgramNames.all()) {
                String base = locate(source, folder, name);
                if (base == null) {
                    continue;
                }
                for (String extension : new String[]{".vsh", ".gsh", ".fsh"}) {
                    if (source.exists(base + extension)) {
                        try {
                            discovery.assemble(base + extension);
                        } catch (SourceAssembler.AssemblyException e) {
                            // Reported in pass 3.
                        }
                    }
                }
            }
            for (String name : COMPUTE_NAMES) {
                String path = locateCompute(source, folder, name);
                if (path != null) {
                    try {
                        discovery.assemble(path);
                    } catch (SourceAssembler.AssemblyException e) {
                        // Reported in pass 3.
                    }
                }
            }
        }

        // Pass 2: options and properties.
        PackOptions options = PackOptions.discover(discovery.rawFiles(), warnings::add);
        for (String rejected : options.applyAll(savedOptions)) {
            warnings.add("Saved option " + rejected + " is not valid for this pack; ignored");
        }
        // As Iris: shaders.properties sees IRIS_FEATURE_<NAME> for every supported flag; the programs
        // and id files only for the flags the pack lists in iris.features.optional.
        Map<String, String> propertiesMacros = new LinkedHashMap<>(environment.propertiesDefines());
        propertiesMacros.putAll(options.macros());
        String propertiesText = source.read("shaders.properties").orElse(null);
        PackProperties properties = propertiesText == null ? PackProperties.empty()
                : PackProperties.parse(propertiesText, propertiesMacros, warnings::add);
        List<String> required = words(properties.get("iris.features.required"));
        List<String> missing = environment.missing(required);
        if (!missing.isEmpty()) {
            throw new IOException(source.name() + " needs features this game cannot give it: "
                    + String.join(", ", missing));
        }
        List<String> optional = words(properties.get("iris.features.optional"));
        for (String name : optional) {
            if (!environment.supports(name)) {
                warnings.add("iris.features.optional: " + name + " is not supported; IRIS_FEATURE_" + name + " left undefined");
            }
        }
        environment = environment.forPack(optional);
        Map<String, String> macros = new LinkedHashMap<>(environment.defines());
        macros.putAll(options.macros());

        // block/item/entity.properties: the root files, and a dimension folder's own where it has one.
        Map<String, ShaderPack.PackIds> ids = new LinkedHashMap<>();
        ShaderPack.PackIds root = readIds(source, "", null, macros, warnings);
        ids.put("", root);
        for (String folder : folders) {
            if (!folder.isEmpty()) {
                ids.put(folder, readIds(source, folder, root, macros, warnings));
            }
        }

        // Pass 3: the programs as they will be compiled.
        SourceAssembler assembler = new SourceAssembler(source, options);
        Map<String, ProgramSource> byBase = new HashMap<>();
        Set<String> failed = new LinkedHashSet<>();
        Map<String, ProgramSet> programSets = new LinkedHashMap<>();
        for (String folder : folders) {
            Map<String, ProgramSource> programs = new LinkedHashMap<>();
            for (String name : ProgramNames.all()) {
                String base = locate(source, folder, name);
                if (base == null || failed.contains(base)
                        || !environment.distantHorizons() && ProgramNames.stage(name) == ProgramNames.Stage.DISTANT_HORIZONS
                        || !properties.isProgramEnabled(folder, name, options, warnings::add)) {
                    continue;
                }
                ProgramSource program = byBase.get(base);
                if (program == null) {
                    program = build(source, assembler, environment, name, base, warnings, overrides);
                    if (program == null) {
                        failed.add(base);
                        continue;
                    }
                    byBase.put(base, program);
                }
                programs.put(name, program);
            }
            programSets.put(folder, new ProgramSet(folder, programs,
                    computes(source, assembler, environment, properties, options, folder, warnings)));
        }
        // Phase 6.1: the pack's settings menu and its texts.
        PackMenu menu = PackMenu.parse(properties, options, warnings::add);
        PackLang lang = PackLang.read(source, language);
        // The images of texture.* / customTexture.* (read now: the pack keeps no files open).
        PackTextures textures = PackTextures.read(source, properties, warnings::add);
        PackImages images = PackImages.parse(properties, propertiesMacros, warnings::add);
        PackBuffers buffers = PackBuffers.parse(properties, propertiesMacros, source::readBinary, warnings::add);
        return new ShaderPack(source.name(), environment, options, properties, programSets, dimensions, ids,
                List.copyOf(new LinkedHashSet<>(warnings)), menu, lang, textures, images, buffers);
    }

    /** A whitespace-separated list directive's words; empty when absent. */
    private static List<String> words(@Nullable String value) {
        List<String> out = new ArrayList<>();
        if (value != null) {
            for (String word : value.trim().split("\\s+")) {
                if (!word.isEmpty()) {
                    out.add(word);
                }
            }
        }
        return out;
    }

    private static ShaderPack.PackIds readIds(ShaderPackSource source, String folder, @Nullable ShaderPack.PackIds fallback,
                                              Map<String, String> macros, List<String> warnings) throws IOException {
        IdMappings[] files = new IdMappings[3];
        String[] kinds = {"block", "item", "entity"};
        for (int i = 0; i < 3; i++) {
            String file = (folder.isEmpty() ? "" : folder + "/") + kinds[i] + ".properties";
            String text = source.read(file).orElse(null);
            if (text != null) {
                files[i] = IdMappings.parse(PackProperties.parse(text, macros, warnings::add, file).inFileOrder(), kinds[i], warnings::add);
            } else if (fallback != null) {
                files[i] = i == 0 ? fallback.blocks() : i == 1 ? fallback.items() : fallback.entities();
            } else {
                files[i] = IdMappings.EMPTY;
            }
        }
        return new ShaderPack.PackIds(files[0], files[1], files[2]);
    }

    /** Path without extension of {@code name}'s fragment shader: in {@code folder}, else the root. */
    @Nullable
    private static String locate(ShaderPackSource source, String folder, String name) {
        if (!folder.isEmpty() && source.exists(folder + "/" + name + ".fsh")) {
            return folder + "/" + name;
        }
        return source.exists(name + ".fsh") ? name : null;
    }

    private static boolean hasAnyProgram(ShaderPackSource source, String folder) {
        for (String name : ProgramNames.all()) {
            if (source.exists(folder + "/" + name + ".fsh")) {
                return true;
            }
        }
        for (String name : COMPUTE_NAMES) {
            if (source.exists(folder + "/" + name + ".csh")) {
                return true;
            }
        }
        return false;
    }

    // ---- compute programs ---------------------------------------------------------------------

    /** Passes whose compute programs come as {@code <pass>.csh, <pass>_a.csh .. <pass>_z.csh}, in pipeline order. */
    private static final List<String> COMPUTE_PASSES;
    /** Every compute file name (without .csh) the loader looks for. */
    private static final List<String> COMPUTE_NAMES;

    static {
        List<String> passes = new ArrayList<>();
        passes.add("shadow");
        for (String prefix : new String[]{"shadowcomp", "prepare", "deferred", "composite"}) {
            for (int i = 0; i < 100; i++) {
                passes.add(i == 0 ? prefix : prefix + i);
            }
        }
        passes.add("final");
        COMPUTE_PASSES = List.copyOf(passes);
        List<String> names = new ArrayList<>();
        for (int i = 0; i < 100; i++) {
            names.add(i == 0 ? "setup" : "setup" + i);
        }
        for (String pass : passes) {
            names.add(pass);
            for (char c = 'a'; c <= 'z'; c++) {
                names.add(pass + "_" + c);
            }
        }
        COMPUTE_NAMES = List.copyOf(names);
    }

    /** Path of {@code name}.csh: in {@code folder}, else the root; null if neither has it. */
    @Nullable
    private static String locateCompute(ShaderPackSource source, String folder, String name) {
        if (!folder.isEmpty() && source.exists(folder + "/" + name + ".csh")) {
            return folder + "/" + name + ".csh";
        }
        return source.exists(name + ".csh") ? name + ".csh" : null;
    }

    /** The compute programs of one folder, by pass: setup first, then the passes in pipeline order. */
    private static Map<String, List<ComputeSource>> computes(ShaderPackSource source, SourceAssembler assembler,
                                                            PackEnvironment environment, PackProperties properties,
                                                            PackOptions options, String folder, List<String> warnings)
            throws IOException {
        Map<String, List<ComputeSource>> out = new LinkedHashMap<>();
        List<ComputeSource> setup = new ArrayList<>();
        for (int i = 0; i < 100; i++) {
            addCompute(setup, i == 0 ? "setup" : "setup" + i, "setup", source, assembler, environment, properties, options,
                    folder, warnings);
        }
        if (!setup.isEmpty()) {
            out.put("setup", List.copyOf(setup));
        }
        for (String pass : COMPUTE_PASSES) {
            List<ComputeSource> list = new ArrayList<>();
            addCompute(list, pass, pass, source, assembler, environment, properties, options, folder, warnings);
            for (char c = 'a'; c <= 'z'; c++) {
                String name = pass + "_" + c;
                if (locateCompute(source, folder, name) == null) {
                    break; // as in Iris: the lettered files stop at the first one missing
                }
                addCompute(list, name, pass, source, assembler, environment, properties, options, folder, warnings);
            }
            if (!list.isEmpty()) {
                out.put(pass, List.copyOf(list));
            }
        }
        return out;
    }

    /** Adds {@code name}.csh to {@code out} if it exists, is enabled and assembles; true if it was added. */
    private static boolean addCompute(List<ComputeSource> out, String name, String pass, ShaderPackSource source,
                                      SourceAssembler assembler, PackEnvironment environment, PackProperties properties,
                                      PackOptions options, String folder, List<String> warnings) throws IOException {
        String path = locateCompute(source, folder, name);
        if (path == null || !properties.isProgramEnabled(folder, name, options, warnings::add)) {
            return false;
        }
        try {
            SourceAssembler.Assembled assembled = assembler.assemble(path);
            Preprocessed text = preprocess(assembled, environment, path, warnings);
            ProgramDirectives directives = ProgramDirectives.parse(text.text, null, text.text, text.macros);
            int[] groups = null;
            float[] render = null;
            ProgramDirectives.Const groupsConst = directives.consts().get("workGroups");
            if (groupsConst != null) {
                groups = parseVector(groupsConst.value(), "ivec3", 3, path, warnings) instanceof float[] f
                        ? new int[]{(int) f[0], (int) f[1], (int) f[2]} : null;
            }
            ProgramDirectives.Const renderConst = directives.consts().get("workGroupsRender");
            if (renderConst != null) {
                render = parseVector(renderConst.value(), "vec2", 2, path, warnings) instanceof float[] f ? f : null;
            }
            String programFolder = path.contains("/") ? ShaderPackSource.parent(path) : "";
            out.add(new ComputeSource(name, pass, programFolder, assembled, groups, render, directives));
            return true;
        } catch (SourceAssembler.AssemblyException e) {
            warnings.add(path + ": " + e.getMessage() + "; program skipped");
            return false;
        }
    }

    /** {@code ivec3(16, 8, 16)} / {@code vec2(0.5, 0.5)} → its numbers, or null with a warning. */
    @Nullable
    static Object parseVector(String value, String type, int count, String file, List<String> warnings) {
        String text = value.strip();
        if (text.startsWith(type) && text.endsWith(")")) {
            String inner = text.substring(type.length()).strip();
            if (inner.startsWith("(")) {
                String[] parts = inner.substring(1, inner.length() - 1).split(",");
                if (parts.length == count) {
                    float[] out = new float[count];
                    try {
                        for (int i = 0; i < count; i++) {
                            out[i] = Float.parseFloat(parts[i].strip().replaceAll("[fF]$", ""));
                        }
                        return out;
                    } catch (NumberFormatException ignored) {
                        // reported below
                    }
                }
            }
        }
        warnings.add(file + ": '" + value + "' is not a " + type + " of numbers; the default work groups are used");
        return null;
    }

    @Nullable
    private static ProgramSource build(ShaderPackSource source, SourceAssembler assembler, PackEnvironment environment,
                                       String name, String base, List<String> warnings, ConstOverrides overrides) throws IOException {
        String folder = base.contains("/") ? ShaderPackSource.parent(base) : "";
        if (!source.exists(base + ".vsh")) {
            warnings.add(base + ".fsh has no " + name + ".vsh next to it; program skipped");
            return null;
        }
        try {
            SourceAssembler.Assembled vertex = assembler.assemble(base + ".vsh");
            SourceAssembler.Assembled geometry = source.exists(base + ".gsh") ? assembler.assemble(base + ".gsh") : null;
            SourceAssembler.Assembled fragment = assembler.assemble(base + ".fsh");
            String vertexText = preprocess(vertex, environment, base + ".vsh", warnings).text;
            String geometryText = geometry == null ? null
                    : preprocess(geometry, environment, base + ".gsh", warnings).text;
            Preprocessed fragmentText = preprocess(fragment, environment, base + ".fsh", warnings);
            ProgramDirectives directives = ProgramDirectives.parse(vertexText, geometryText, fragmentText.text,
                    fragmentText.macros);
            Map<String, String> replacements = overrides.replacements(directives);
            if (!replacements.isEmpty()) {
                // 8.1: the player's shadow limits, written into the pack's own consts, then parsed again.
                vertex = new SourceAssembler.Assembled(ConstOverrides.rewrite(vertex.text(), replacements), vertex.files());
                if (geometry != null) {
                    geometry = new SourceAssembler.Assembled(ConstOverrides.rewrite(geometry.text(), replacements), geometry.files());
                }
                fragment = new SourceAssembler.Assembled(ConstOverrides.rewrite(fragment.text(), replacements), fragment.files());
                vertexText = preprocess(vertex, environment, base + ".vsh", warnings).text;
                geometryText = geometry == null ? null : preprocess(geometry, environment, base + ".gsh", warnings).text;
                fragmentText = preprocess(fragment, environment, base + ".fsh", warnings);
                directives = ProgramDirectives.parse(vertexText, geometryText, fragmentText.text, fragmentText.macros);
            }
            return new ProgramSource(name, folder, vertex, geometry, fragment, directives);
        } catch (SourceAssembler.AssemblyException e) {
            warnings.add(base + ": " + e.getMessage() + "; program skipped");
            return null;
        }
    }

    private record Preprocessed(String text, Map<String, String> macros) {
    }

    private static Preprocessed preprocess(SourceAssembler.Assembled assembled, PackEnvironment environment,
                                           String file, List<String> warnings) {
        GlslPreprocessor preprocessor = new GlslPreprocessor(environment.defines(),
                w -> warnings.add(file + " (assembled) " + w));
        String text = preprocessor.process(assembled.text());
        return new Preprocessed(text, preprocessor.macros());
    }
}
