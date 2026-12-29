package com.NiceMan9018.AetherionCore.aetherion_core.shader.pack;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.Test;

class PackEnvironmentTest {
    private static double eval(String expression, PackEnvironment environment) {
        GlslPreprocessor preprocessor = new GlslPreprocessor(environment.defines(), w -> {
        });
        return PackExpression.evaluate(expression, preprocessor.resolver());
    }

    private static PackEnvironment base() {
        return PackEnvironment.standard(12101, 460, 460, "Windows 11", "NVIDIA Corporation", "NVIDIA GeForce RTX 4050");
    }

    @Test
    void withoutIrisPacksTakeTheirOptiFinePaths() {
        PackEnvironment env = base();
        assertEquals(0, eval("defined IS_IRIS", env));
        assertEquals(0, eval("IRIS_VERSION >= 10800", env));
    }

    @Test
    void withIrisAddsOnlyWhatAetherionSupports() {
        PackEnvironment env = base().withIris();
        assertEquals(1, eval("defined IS_IRIS", env));
        assertEquals(1, eval("defined IRIS_HAS_TRANSLUCENCY_SORTING", env));
        Map<String, String> d = env.defines();
        assertEquals(1, eval("IRIS_TAG_SUPPORT >= 2", env));
        assertFalse(d.containsKey("IRIS_HAS_CONNECTED_TEXTURES"));
        assertFalse(d.keySet().stream().anyMatch(k -> k.startsWith("IRIS_FEATURE_")));
        // The base macros stay.
        assertEquals(12101, eval("MC_VERSION", env));
    }

    @Test
    void irisVersionSkipsComplementarysOldIrisWorkarounds() {
        PackEnvironment env = base().withIris();
        // Clouds and camera position: the Iris 1.8+ code.
        assertEquals(1, eval("IRIS_VERSION >= 10800", env));
        // Moon discarded in the sky (1.8.0 - 1.8.4) and the sun drawn as the moon (< 1.8.14): neither applies.
        assertEquals(0, eval("IRIS_VERSION >= 10800 && IRIS_VERSION < 10805", env));
        assertEquals(0, eval("IRIS_VERSION < 10814", env));
        // Complementary's Fancy Glass stays on: translucency sorting is reported.
        assertEquals(0, eval("defined IS_IRIS && !defined IRIS_HAS_TRANSLUCENCY_SORTING", env));
    }

    @Test
    void extensionsBecomeMcMacros() {
        PackEnvironment env = base().withExtensions(java.util.List.of("GL_EXT_shader_image_load_store",
                "GL_ARB_compute_shader", "not an extension", "GL_bad-name"));
        org.junit.jupiter.api.Assertions.assertTrue(env.defines().containsKey("MC_GL_EXT_shader_image_load_store"));
        org.junit.jupiter.api.Assertions.assertTrue(env.defines().containsKey("MC_GL_ARB_compute_shader"));
        org.junit.jupiter.api.Assertions.assertFalse(env.defines().keySet().stream()
                .anyMatch(k -> k.contains("not") || k.contains("bad")));
    }

    @Test
    void featureFlagsFollowIris() {
        PackEnvironment env = base().withStorageBuffers();
        // shaders.properties sees every supported flag.
        Map<String, String> props = env.propertiesDefines();
        assertTrue(props.containsKey("IRIS_FEATURE_BLOCK_EMISSION_ATTRIBUTE"));
        assertTrue(props.containsKey("IRIS_FEATURE_ENTITY_TRANSLUCENT"));
        assertTrue(props.containsKey("IRIS_FEATURE_SSBO"));
        assertFalse(props.containsKey("IRIS_FEATURE_CUSTOM_IMAGES"));
        assertFalse(props.containsKey("IRIS_FEATURE_TESSELLATION_SHADERS"));
        // Programs: only listed, supported flags, spelled as listed; unknown ones (FADE_VARIABLE is newer than 1.8.14) left out.
        PackEnvironment programs = env.forPack(List.of("SSBO", "BLOCK_EMISSION_ATTRIBUTE", "FADE_VARIABLE", "CUSTOM_IMAGES",
                "entity_translucent"));
        assertTrue(programs.defines().containsKey("IRIS_FEATURE_SSBO"));
        assertTrue(programs.defines().containsKey("IRIS_FEATURE_BLOCK_EMISSION_ATTRIBUTE"));
        assertTrue(programs.defines().containsKey("IRIS_FEATURE_entity_translucent"));
        assertFalse(programs.defines().containsKey("IRIS_FEATURE_ENTITY_TRANSLUCENT"));
        assertFalse(programs.defines().containsKey("IRIS_FEATURE_FADE_VARIABLE"));
        assertFalse(programs.defines().containsKey("IRIS_FEATURE_CUSTOM_IMAGES"));
        assertFalse(env.defines().keySet().stream().anyMatch(k -> k.startsWith("IRIS_FEATURE_")));
        assertEquals(List.of("tesselation_shaders", "UNKNOWN_THING"),
                env.missing(List.of("ssbo", "tesselation_shaders", "UNKNOWN_THING", "HIGHER_SHADOWCOLOR")));
    }

    private static Path pack(Path root, String properties) throws IOException {
        Path shaders = root.resolve("shaders");
        Files.createDirectories(shaders);
        Files.writeString(shaders.resolve("shaders.properties"), properties);
        Files.writeString(shaders.resolve("gbuffers_terrain.vsh"), "#version 330 compatibility\n"
                + "void main() { gl_Position = vec4(0.0); }\n");
        Files.writeString(shaders.resolve("gbuffers_terrain.fsh"), "#version 330 compatibility\n"
                + "void main() { gl_FragData[0] = vec4(1.0); }\n");
        return root;
    }

    @Test
    void theLoaderDefinesListedFlagsOnly(@TempDir Path root) throws Exception {
        // Complementary's pattern: test a flag in shaders.properties before using it.
        ShaderPack loaded = ShaderPackLoader.load(pack(root, """
                iris.features.optional = BLOCK_EMISSION_ATTRIBUTE FADE_VARIABLE
                #ifdef IRIS_FEATURE_ENTITY_TRANSLUCENT
                program.gbuffers_terrain.enabled = true
                #else
                program.gbuffers_terrain.enabled = false
                #endif
                """), base(), Map.of());
        // shaders.properties saw ENTITY_TRANSLUCENT (supported, unlisted): the program stays enabled.
        assertTrue(loaded.programsFor("minecraft:overworld").get("gbuffers_terrain") != null);
        // The programs are compiled with the pack's environment: the listed flag only.
        assertTrue(loaded.environment().defines().containsKey("IRIS_FEATURE_BLOCK_EMISSION_ATTRIBUTE"));
        assertFalse(loaded.environment().defines().containsKey("IRIS_FEATURE_ENTITY_TRANSLUCENT"));
        assertTrue(loaded.warnings().stream().anyMatch(w -> w.contains("FADE_VARIABLE")), loaded.warnings()::toString);
    }

    @Test
    void aPackRequiringAMissingFeatureIsRefused(@TempDir Path root) throws Exception {
        IOException e = assertThrows(IOException.class, () -> ShaderPackLoader.load(pack(root,
                "iris.features.required = TESSELLATION_SHADERS SSBO\n"), base(), Map.of()));
        assertTrue(e.getMessage().contains("TESSELLATION_SHADERS, SSBO"), e.getMessage());
        ShaderPackLoader.load(pack(root, "iris.features.required = SSBO\n"), base().withStorageBuffers(), Map.of());
    }

    @Test
    void distantHorizonsMacrosAndPrograms(@TempDir Path dir) throws IOException {
        assertEquals(12, eval("DH_BLOCK_WATER", base()));
        assertEquals(15, eval("DH_BLOCK_ILLUMINATED", base()));
        assertEquals(0, eval("defined DISTANT_HORIZONS", base().withIris()));
        Path shaders = Files.createDirectories(dir.resolve("pack/shaders"));
        for (String name : List.of("dh_terrain", "gbuffers_terrain")) {
            Files.writeString(shaders.resolve(name + ".vsh"), "#version 120\nvoid main() { gl_Position = ftransform(); }\n");
            Files.writeString(shaders.resolve(name + ".fsh"), "#version 120\nvoid main() { gl_FragData[0] = vec4(1.0); }\n");
        }
        Files.writeString(shaders.resolve("shaders.properties"),
                "#ifdef DISTANT_HORIZONS\ndhShadow.enabled = false\ndhClouds = off\n#endif\n");
        ShaderPack without = ShaderPackLoader.load(dir.resolve("pack"), base(), Map.of());
        assertEquals(null, without.programsFor("minecraft:overworld").resolve("dh_water"));
        assertEquals(new DhSettings(null, null), DhSettings.of(without.properties(), w -> { }));
        ShaderPack with = ShaderPackLoader.load(dir.resolve("pack"), base().withDistantHorizons(), Map.of());
        ProgramSet set = with.programsFor("minecraft:overworld");
        assertEquals("dh_terrain", set.resolve("dh_water").name());
        assertEquals("dh_terrain", set.resolve("dh_generic").name());
        assertEquals(null, set.resolve("dh_shadow"));
        assertFalse(ProgramNames.isGbuffers("dh_terrain"));
        assertEquals(new DhSettings(false, false), DhSettings.of(with.properties(), w -> { }));
    }
}
