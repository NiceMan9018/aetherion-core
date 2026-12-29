package com.NiceMan9018.AetherionCore.aetherion_core.shader.pipeline;

import com.NiceMan9018.AetherionCore.aetherion_core.shader.glsl.GlslPatcher;
import com.NiceMan9018.AetherionCore.aetherion_core.shader.pack.ProgramSet;
import org.lwjgl.opengl.GL20C;
import com.NiceMan9018.AetherionCore.aetherion_core.shader.pack.ProgramSource;
import com.NiceMan9018.AetherionCore.aetherion_core.shader.pack.ShaderPack;
import com.NiceMan9018.AetherionCore.aetherion_core.shader.uniform.CustomUniforms;
import com.NiceMan9018.AetherionCore.aetherion_core.shader.uniform.UniformValues;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Compiles and links every program of a pack (all stages, all dimension folders) in the live GL
 * context and reports how many succeed, with the most common first errors. Measures what the
 * {@code GlslPatcher} still misses. Render thread only; nothing is drawn.
 */
public final class PackCompileTest {
    private static final int[] ALL_TARGETS = {0, 1, 2, 3, 4, 5, 6, 7};

    /**
     * @param failures   program path → first lines of the error
     * @param unsupplied active uniforms no built-in or custom uniform supplies → programs using them;
     *                   a name starting with "!" failed to upload (GL error)
     * @param customWarnings custom uniform definitions that were dropped
     * @param terrainTotal    terrain/water gbuffers programs also compiled for Aetherion's terrain vertex
     *                        (Phase 4b.5b); their failures are in {@code failures} with a "[terrain]" suffix
     */
    public record Report(String pack, int total, int compiled, Map<String, String> failures,
                         List<Map.Entry<String, Integer>> topErrors, Map<String, Integer> unsupplied,
                         int customUniforms, List<String> customWarnings, int terrainTotal, int terrainCompiled,
                         int dhTotal, int dhCompiled) {
        public String summary() {
            StringBuilder out = new StringBuilder();
            out.append(pack).append(": ").append(compiled).append('/').append(total).append(" programs compile, ")
                    .append(terrainCompiled).append('/').append(terrainTotal).append(" for Aetherion terrain");
            if (dhTotal > 0) {
                out.append(", ").append(dhCompiled).append('/').append(dhTotal).append(" for Distant Horizons");
            }
            for (Map.Entry<String, Integer> error : topErrors) {
                out.append("\n  ").append(error.getValue()).append("x ").append(error.getKey());
            }
            out.append("\n  custom uniforms: ").append(customUniforms).append(", dropped: ").append(customWarnings.size());
            for (String warning : customWarnings.subList(0, Math.min(5, customWarnings.size()))) {
                out.append("\n    ").append(warning);
            }
            out.append("\n  unsupplied uniforms: ").append(unsupplied.isEmpty() ? "none" : unsupplied.toString());
            return out.toString();
        }
    }

    private PackCompileTest() {
    }

    public static Report run(ShaderPack pack) {
        int maxGlsl = PackPipeline.maxGlslVersion(pack);
        UniformValues values = new UniformValues();
        values.updateCelestial();
        CustomUniforms custom = new CustomUniforms(pack.properties().all(), values, name -> -1);
        custom.update();
        Map<String, Integer> unsupplied = new java.util.TreeMap<>();
        Set<ProgramSource> seen = Collections.newSetFromMap(new IdentityHashMap<>());
        Map<String, String> failures = new LinkedHashMap<>();
        Map<String, Integer> errorCounts = new LinkedHashMap<>();
        int total = 0;
        int compiled = 0;
        int terrainTotal = 0;
        int terrainCompiled = 0;
        int dhTotal = 0;
        int dhCompiled = 0;
        for (ProgramSet set : pack.programSets().values()) {
            for (ProgramSource source : set.programs().values()) {
                if (!seen.add(source)) {
                    continue;
                }
                String path = (source.folder().isEmpty() ? "" : source.folder() + "/") + source.name();
                if (source.stage() == com.NiceMan9018.AetherionCore.aetherion_core.shader.pack.ProgramNames.Stage.DISTANT_HORIZONS) {
                    // Only DH's vertices make sense for these; dh_terrain also stands in for dh_generic.
                    for (GlslPatcher.DhVertices vertices : dhVertices(set, source.name())) {
                        dhTotal++;
                        String error = compileGeometry(source, maxGlsl, pack, GlslPatcher.Geometry.forDistantHorizons(vertices), id -> {
                            ProgramBindings bindings = new ProgramBindings(id, custom, 0, true, null, "gbuffers");
                            bindings.uploadCheck(values, custom);
                            bindings.unsupplied.stream().filter(name -> !isPackImage(pack, name))
                                    .forEach(name -> unsupplied.merge(name, 1, Integer::sum));
                        });
                        if (error == null) {
                            dhCompiled++;
                        } else {
                            failures.put(path + " [" + vertices + "]", error);
                            errorCounts.merge(firstError(error), 1, Integer::sum);
                        }
                    }
                    continue;
                }
                total++;
                try {
                    PackProgram program = new PackProgram(source, ALL_TARGETS, maxGlsl, pack.environment().defines(), custom, null, "composite", Set.of());
                    program.bindings.uploadCheck(values, custom);
                    program.bindings.unsupplied.stream().filter(name -> !isPackImage(pack, name))
                            .forEach(name -> unsupplied.merge(name, 1, Integer::sum));
                    program.close();
                    compiled++;
                } catch (IllegalStateException e) {
                    String message = e.getMessage();
                    failures.put(path, message);
                    errorCounts.merge(firstError(message), 1, Integer::sum);
                }
                if (drawsAetherionTerrain(source.name())) {
                    terrainTotal++;
                    String error = compileGeometry(source, maxGlsl, pack, GlslPatcher.Geometry.forAetherionTerrain(), id -> {
                    });
                    if (error == null) {
                        terrainCompiled++;
                    } else {
                        failures.put(path + " [terrain]", error);
                        errorCounts.merge(firstError(error), 1, Integer::sum);
                    }
                }
            }
        }
        // Compute programs (custom images): only where the context has compute shaders.
        if (PackPipelines.customImagesActive()) {
            Set<com.NiceMan9018.AetherionCore.aetherion_core.shader.pack.ComputeSource> seenComputes =
                    Collections.newSetFromMap(new IdentityHashMap<>());
            for (ProgramSet set : pack.programSets().values()) {
                for (List<com.NiceMan9018.AetherionCore.aetherion_core.shader.pack.ComputeSource> list : set.computes().values()) {
                    for (var source : list) {
                        if (!seenComputes.add(source)) {
                            continue;
                        }
                        total++;
                        String path = (source.folder().isEmpty() ? "" : source.folder() + "/") + source.name() + ".csh";
                        try {
                            PackComputeProgram program = new PackComputeProgram(source, maxGlsl, pack.environment().defines(),
                                    custom, null, "composite", Set.of());
                            program.bindings.uploadCheck(values, custom);
                            program.bindings.unsupplied.stream().filter(name -> !isPackImage(pack, name))
                                    .forEach(name -> unsupplied.merge(name, 1, Integer::sum));
                            program.close();
                            compiled++;
                        } catch (IllegalStateException e) {
                            failures.put(path, e.getMessage());
                            errorCounts.merge(firstError(e.getMessage()), 1, Integer::sum);
                        }
                    }
                }
            }
        }
        List<Map.Entry<String, Integer>> top = new ArrayList<>(errorCounts.entrySet());
        top.sort((a, b) -> b.getValue() - a.getValue());
        return new Report(pack.name(), total, compiled, failures, List.copyOf(top.subList(0, Math.min(10, top.size()))),
                unsupplied, custom.count(), custom.warnings(), terrainTotal, terrainCompiled, dhTotal, dhCompiled);
    }

    /** A custom image's image or sampler name: bound by the pipeline, not by the compile test (it has no images). */
    private static boolean isPackImage(ShaderPack pack, String name) {
        return pack.images().indexOfImage(name) >= 0 || pack.images().indexOfSampler(name) >= 0;
    }

    /** Programs Aetherion's terrain layers can be routed to (water's fallback, and the shadow pass since 4b.5d). */
    private static boolean drawsAetherionTerrain(String program) {
        return program.startsWith("gbuffers_terrain") || program.equals("gbuffers_water")
                || List.of("shadow", "shadow_solid", "shadow_cutout", "shadow_water").contains(program);
    }

    private static List<GlslPatcher.DhVertices> dhVertices(ProgramSet set, String program) {
        return switch (program) {
            case "dh_generic" -> List.of(GlslPatcher.DhVertices.GENERIC);
            case "dh_terrain" -> set.get("dh_generic") == null ? List.of(GlslPatcher.DhVertices.values())
                    : List.of(GlslPatcher.DhVertices.TERRAIN);
            default -> List.of(GlslPatcher.DhVertices.TERRAIN);
        };
    }

    /**
     * Patches and links a geometry program for Aetherion's extended terrain vertex, as
     * {@code PackShaderInstance} does, without the ShaderInstance around it, or for DH's vertices.
     * Null when it links; {@code linked} then gets the program before it is deleted.
     */
    @javax.annotation.Nullable
    private static String compileGeometry(ProgramSource source, int maxGlsl, ShaderPack pack, GlslPatcher.Geometry geometry,
                                          java.util.function.IntConsumer linked) {
        int program = 0;
        try {
            program = GeometryLinker.link(source, maxGlsl, pack.environment().defines(), geometry);
            linked.accept(program);
            return null;
        } catch (RuntimeException e) {
            return String.valueOf(e.getMessage());
        } finally {
            if (program != 0) {
                GL20C.glDeleteProgram(program);
            }
        }
    }

    /** The first error line without its file:line prefix, so equal causes group together. */
    static String firstError(String message) {
        String[] lines = message.split("\n");
        for (int i = 1; i < lines.length; i++) {
            String line = lines[i].strip();
            if (line.isEmpty()) {
                continue;
            }
            int colon = line.indexOf(": ");
            String text = colon >= 0 && line.substring(0, colon).matches(".*:\\d+") ? line.substring(colon + 2) : line;
            return text.length() > 140 ? text.substring(0, 140) : text;
        }
        return lines[0];
    }
}
