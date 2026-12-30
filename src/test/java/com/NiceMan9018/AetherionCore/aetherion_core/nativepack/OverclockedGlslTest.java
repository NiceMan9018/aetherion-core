package com.NiceMan9018.AetherionCore.aetherion_core.nativepack;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Function;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.lwjgl.util.shaderc.Shaderc;

/**
 * Every program Overclocked can ask for, given to the reference compiler (glslang, through shaderc) as the GLSL 3.30 it
 * says it is. The driver at hand accepts more than it has to; what passes here is no more than OpenGL 3.3 promises
 * everywhere.
 */
class OverclockedGlslTest {
    private static final Path PACK = Path.of("packs/Overclocked");
    private static final List<String> BLOCK = List.of("Position", "Color", "UV0", "UV2", "Normal");
    private static final List<String> ENTITY = List.of("Position", "Color", "UV0", "UV1", "UV2", "Normal");

    private static long compiler;
    private static long options;

    @BeforeAll
    static void start() {
        org.junit.jupiter.api.Assumptions.assumeTrue(java.nio.file.Files.exists(PACK), "Overclocked has a repository of its own");
        compiler = Shaderc.shaderc_compiler_initialize();
        options = Shaderc.shaderc_compile_options_initialize();
        Shaderc.shaderc_compile_options_set_target_env(options, Shaderc.shaderc_target_env_opengl, Shaderc.shaderc_env_version_opengl_4_5);
        // Only what it writes needs these, and OpenGL 3.3 has no way to give them in the text.
        Shaderc.shaderc_compile_options_set_auto_map_locations(options, true);
        Shaderc.shaderc_compile_options_set_auto_bind_uniforms(options, true);
    }

    @AfterAll
    static void stop() {
        if (compiler == 0) {
            return;
        }
        Shaderc.shaderc_compile_options_release(options);
        Shaderc.shaderc_compiler_release(compiler);
    }

    /** What the vertices of a kind of draw carry in the game; null: Aetherion's terrain. */
    private static List<List<String>> formats(DrawKind kind) {
        return switch (kind) {
            case TERRAIN, TRANSLUCENT_TERRAIN -> java.util.Collections.singletonList(null);
            case ENTITY -> List.of(ENTITY, BLOCK);
            case GLOW -> List.of(ENTITY, BLOCK, List.of("Position", "Color"));
            case GLINT -> List.of(List.of("Position", "UV0"));
            case CRUMBLING -> List.of(BLOCK);
            case TEXT -> List.of(List.of("Position", "Color", "UV0", "UV2"));
            case PARTICLE, WEATHER -> List.of(List.of("Position", "UV0", "Color", "UV2"));
            case CLOUDS -> List.of(List.of("Position", "UV0", "Color", "Normal"));
            case LINES -> List.of(List.of("Position", "Color", "Normal"));
            case END_PORTAL -> List.of(List.of("Position"));
            case PLAIN -> List.of(List.of("Position"), List.of("Position", "Color"), List.of("Position", "Color", "UV2"),
                    List.of("Position", "UV0"), List.of("Position", "UV0", "Color"), List.of("Position", "Color", "UV0", "UV2"));
        };
    }

    private static List<NativePipeline.Text> passes(NativePack pack, boolean canGather) {
        PackTextures textures = new PackTextures(pack.manifest());
        List<NativePipeline.Text> out = new ArrayList<>();
        for (PackManifest.Pass pass : pack.manifest().passes()) {
            if (PackManifest.PORTALS.equals(pass.condition()) || PackManifest.holds(pass.condition(), pack.defines(), pass.name())) {
                out.add(NativePipeline.text(pack, textures, pass, canGather));
                textures.use(pass.inputs());
            }
        }
        assertEquals(List.of("albedo", "surface", "material"), textures.started());
        out.add(NativePipeline.startText(pack, textures));
        return out;
    }

    private static List<NativePipeline.Text> geometry(NativePack pack) {
        PackTextures textures = new PackTextures(pack.manifest());
        List<NativePipeline.Text> out = new ArrayList<>();
        for (NativePipeline.Step step : NativePipeline.Step.values()) {
            for (DrawKind kind : DrawKind.values()) {
                PackManifest.Geometry program = NativePipeline.declared(pack, step, kind);
                for (List<String> format : program == null ? List.<List<String>>of() : formats(kind)) {
                    out.add(NativePipeline.text(pack, textures, program, step, kind, format, 0.0F, false));
                    if (kind == DrawKind.TERRAIN) {
                        out.add(NativePipeline.text(pack, textures, program, step, kind, format, 0.5F, false));
                    }
                }
            }
        }
        return out;
    }

    private static NativePack load(String id, Function<PackManifest.Option, String> chosen) throws IOException {
        Map<String, String> values = new TreeMap<>();
        for (PackManifest.Option option : NativePack.load(PACK, id, Map.of()).manifest().options()) {
            values.put(option.name(), chosen.apply(option));
        }
        return NativePack.load(PACK, id, values);
    }

    /** The compiler's complaint, or null. */
    private static String complaint(String name, ShaderText.Assembled stage, int kind) {
        long result = Shaderc.shaderc_compile_into_spv(compiler, stage.text(), kind, "shader", "main", options);
        try {
            return Shaderc.shaderc_result_get_compilation_status(result) == Shaderc.shaderc_compilation_status_success ? null
                    : name + ":\n" + stage.readable(Shaderc.shaderc_result_get_error_message(result));
        } finally {
            Shaderc.shaderc_result_release(result);
        }
    }

    private static List<String> complaints(List<NativePipeline.Text> programs) {
        return programs.parallelStream().flatMap(program -> Stream.of(
                        complaint(program.name() + " (vertex)", program.vertex(), Shaderc.shaderc_glsl_vertex_shader),
                        complaint(program.name() + " (fragment)", program.fragment(), Shaderc.shaderc_glsl_fragment_shader)))
                .filter(java.util.Objects::nonNull).distinct().toList();
    }

    @Test
    void everyProgramIsGlsl330() throws IOException {
        List<NativePipeline.Text> programs = new ArrayList<>();
        for (String id : NativePack.idsOf(PACK)) {
            NativePack usual = NativePack.load(PACK, id, Map.of());
            programs.addAll(passes(usual, true));
            for (NativePack pack : List.of(usual, load(id, option -> option.values().getFirst()), load(id, option -> option.values().getLast()))) {
                programs.addAll(passes(pack, false));
                programs.addAll(geometry(pack));
            }
        }
        assertTrue(programs.size() > 300, () -> programs.size() + " programs");
        assertEquals("", String.join("\n\n", complaints(programs)));
    }

    /** The compiler would say so if there was something newer. */
    @Test
    void newerGlslIsNoticed() {
        for (String newer : List.of("textureGather(picture, vec2(0.5))", "vec4(fma(1.0, 2.0, 3.0))", "vec4(float(bitCount(3)))", "1.0.xxxx")) {
            ShaderText.Assembled stage = new ShaderText(PackFiles.of(Map.of("a.frag", "uniform sampler2D picture;\nout vec4 color;\nvoid main() {\n    color = "
                    + newer + ";\n}\n")), Map.of()).file("a.frag");
            String complaint = complaint("test", stage, Shaderc.shaderc_glsl_fragment_shader);
            assertTrue(complaint != null && complaint.contains("a.frag:4"), newer + ": " + complaint);
        }
    }

    /** As many texture units as a graphics card with OpenGL 3.3 is sure to have, in all and in one program. */
    @Test
    void itFitsTheTextureUnitsOfOpenGl33() throws IOException {
        for (String id : NativePack.idsOf(PACK)) {
            NativePack pack = NativePack.load(PACK, id, Map.of());
            assertTrue(new PackTextures(pack.manifest()).unitsNeeded <= 48);
            Stream.concat(passes(pack, false).stream(), geometry(pack).stream())
                    .forEach(program -> assertTrue(program.units().size() < 16, program.name() + " " + program.units()));
        }
    }
}
