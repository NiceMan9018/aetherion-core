package com.NiceMan9018.AetherionCore.aetherion_core.shader.pack;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.OutputStream;
import java.net.URISyntaxException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ShaderPackLoaderTest {
    private static final PackEnvironment ENV = PackEnvironment.standard(12101, 450, 450, "Windows 11",
            "NVIDIA Corporation", "NVIDIA GeForce RTX 4050 Laptop GPU/PCIe/SSE2");

    static Path fixture() throws URISyntaxException {
        return Path.of(ShaderPackLoaderTest.class.getResource("/packs/fixture").toURI());
    }

    static ShaderPack load(Map<String, String> options) throws Exception {
        return ShaderPackLoader.load(fixture(), ENV, options);
    }

    @Test
    void environmentDetectsVendorAndOs() {
        assertTrue(ENV.defines().containsKey("MC_OS_WINDOWS"));
        assertTrue(ENV.defines().containsKey("MC_GL_VENDOR_NVIDIA"));
        assertTrue(ENV.defines().containsKey("MC_GL_RENDERER_GEFORCE"));
        assertEquals("12101", ENV.defines().get("MC_VERSION"));
        PackEnvironment intel = PackEnvironment.standard(12101, 330, 330, "Linux", "Intel Corporation", "Mesa Intel UHD");
        assertTrue(intel.defines().containsKey("MC_GL_VENDOR_INTEL"), "'Corporation' must not read as ATI");
    }

    @Test
    void discoversOptionsButNotIncludeGuards() throws Exception {
        PackOptions options = load(Map.of()).options();
        assertEquals(ShaderOption.Kind.TOGGLE, options.get("SHADOWS").kind());
        assertEquals("true", options.get("SHADOWS").defaultValue());
        assertEquals("Sun shadows", options.get("SHADOWS").comment());
        assertEquals("false", options.get("BLOOM").defaultValue());
        assertEquals(ShaderOption.Kind.DEFINE, options.get("QUALITY").kind());
        assertEquals(List.of("1", "2", "3"), options.get("QUALITY").allowedValues());
        assertEquals(ShaderOption.Kind.CONST, options.get("shadowMapResolution").kind());
        assertEquals("lib/settings.glsl", options.get("SHADOWS").file());
        assertNull(options.get("SETTINGS_GLSL"), "include guard is not an option");
        assertEquals(4, options.all().size());
    }

    @Test
    void readsPropertiesWithOptionMacros() throws Exception {
        ShaderPack defaults = load(Map.of());
        assertEquals("true", defaults.properties().get("shadow.enabled"));
        assertEquals("false", defaults.properties().get("sun"));
        ShaderPack noShadows = load(Map.of("SHADOWS", "false"));
        assertEquals("false", noShadows.properties().get("shadow.enabled"));
    }

    @Test
    void buildsRootProgramSetWithFallbacksAndWarnings() throws Exception {
        ShaderPack pack = load(Map.of());
        ProgramSet root = pack.programsFor("minecraft:overworld");
        assertEquals("", root.folder());
        assertNotNull(root.get("gbuffers_terrain"));
        assertNotNull(root.get("composite"));
        assertNotNull(root.get("final"));
        assertNull(root.get("composite1"), "disabled by program.composite1.enabled=BLOOM");
        assertNull(root.get("deferred"), "missing include");
        assertNull(root.get("prepare"), "include cycle");
        assertNull(root.get("gbuffers_water"), "no vertex shader");
        assertSame(root.get("gbuffers_terrain"), root.resolve("gbuffers_water"));
        assertSame(root.get("gbuffers_textured"), root.resolve("gbuffers_entities"));
        assertNull(root.resolve("gbuffers_basic"));

        List<String> warnings = pack.warnings();
        assertTrue(warnings.stream().anyMatch(w -> w.contains("missing.glsl")), warnings::toString);
        assertTrue(warnings.stream().anyMatch(w -> w.contains("Include cycle")), warnings::toString);
        assertTrue(warnings.stream().anyMatch(w -> w.contains("gbuffers_water.vsh")), warnings::toString);
        assertEquals(List.of("composite"), root.stage(ProgramNames.Stage.COMPOSITE).stream().map(ProgramSource::name).toList());
    }

    @Test
    void readsDirectivesFromActiveBranchesOnly() throws Exception {
        ProgramDirectives on = load(Map.of()).programsFor("minecraft:overworld").get("gbuffers_terrain").directives();
        assertArrayEquals(new int[]{0, 1, 12}, on.renderTargets());
        assertEquals("RGBA16F", on.consts().get("colortex0Format").value());
        assertEquals("RGB10_A2", on.consts().get("colortex12Format").value());
        assertEquals("2048", on.consts().get("shadowMapResolution").value());

        ProgramDirectives off = load(Map.of("SHADOWS", "false", "QUALITY", "1", "shadowMapResolution", "4096"))
                .programsFor("minecraft:overworld").get("gbuffers_terrain").directives();
        assertArrayEquals(new int[]{0}, off.renderTargets());
        assertNull(off.consts().get("colortex12Format"));
        assertEquals("4096", off.consts().get("shadowMapResolution").value());
    }

    @Test
    void appliesOptionValuesToTheCompiledSource() throws Exception {
        ShaderPack pack = load(Map.of("SHADOWS", "false", "BLOOM", "true", "QUALITY", "3"));
        String fragment = pack.programsFor("minecraft:overworld").get("gbuffers_terrain").fragment().text();
        assertTrue(fragment.contains("//#define SHADOWS // Sun shadows"), fragment);
        assertTrue(fragment.contains("#define QUALITY 3 // Overall quality [1 2 3]"), fragment);
        ProgramSource composite1 = pack.programsFor("minecraft:overworld").get("composite1");
        assertNotNull(composite1, "enabled once BLOOM is on");
        assertArrayEquals(new int[]{4}, composite1.directives().renderTargets());
        assertEquals(Map.of("BLOOM", "true", "QUALITY", "3", "SHADOWS", "false"), pack.options().changedValues());
    }

    @Test
    void rejectsUnknownSavedOptions() throws Exception {
        ShaderPack pack = load(Map.of("QUALITY", "9", "NOPE", "1"));
        assertEquals("2", pack.options().value("QUALITY"));
        assertEquals(2, pack.warnings().stream().filter(w -> w.startsWith("Saved option")).count());
    }

    @Test
    void marksIncludedFilesWithLineDirectives() throws Exception {
        SourceAssembler.Assembled fragment = load(Map.of()).programsFor("minecraft:overworld")
                .get("gbuffers_terrain").fragment();
        assertEquals(List.of("gbuffers_terrain.fsh", "lib/common.glsl", "lib/settings.glsl"), fragment.files());
        String text = fragment.text();
        assertTrue(text.startsWith("#version 330 compatibility\n#line 2 0\n#line 1 1\n#line 1 2\n"), text);
        assertTrue(text.contains("#line 2 1\nvec3 common_fn()"), text);
        assertTrue(text.contains("#line 3 0\n"), text);
    }

    @Test
    void usesDimensionFoldersWithRootFallback() throws Exception {
        ShaderPack pack = load(Map.of());
        assertEquals(List.of("", "world-1"), List.copyOf(pack.programSets().keySet()), "world0/world1 do not exist");
        ProgramSet nether = pack.programsFor("minecraft:the_nether");
        assertEquals("world-1", nether.folder());
        assertNull(nether.get("composite"), "program.world-1/composite.enabled=false");
        assertEquals("world-1", nether.get("gbuffers_terrain").folder());
        assertEquals("", nether.get("final").folder(), "root program used where the folder has none");
        assertEquals("", pack.programsFor("minecraft:the_end").folder());
        assertEquals("", pack.programsFor("othermod:dim").folder());
    }

    @Test
    void loadsZipWithTopLevelFolder(@TempDir Path temp) throws Exception {
        Path zip = temp.resolve("Fixture.zip");
        Path fixture = fixture();
        try (ZipOutputStream out = new ZipOutputStream(Files.newOutputStream(zip));
             Stream<Path> files = Files.walk(fixture)) {
            for (Path file : files.filter(Files::isRegularFile).toList()) {
                out.putNextEntry(new ZipEntry("Fixture v1/" + fixture.relativize(file).toString().replace('\\', '/')));
                Files.copy(file, (OutputStream) out);
                out.closeEntry();
            }
        }
        ShaderPack pack = ShaderPackLoader.load(zip, ENV, Map.of());
        assertEquals("Fixture.zip", pack.name());
        assertEquals(4, pack.options().all().size());
        assertNotNull(pack.programsFor("minecraft:the_nether").get("gbuffers_terrain"));
        assertArrayEquals(new int[]{0, 1, 12},
                pack.programsFor("minecraft:overworld").get("gbuffers_terrain").directives().renderTargets());
    }

    @Test
    void savesAndLoadsChangedOptions(@TempDir Path temp) throws Exception {
        ShaderPack pack = load(Map.of());
        assertTrue(pack.options().set("BLOOM", "true"));
        assertFalse(pack.options().set("BLOOM", "maybe"));
        assertTrue(pack.options().set("QUALITY", "2")); // the default: not saved
        Path file = temp.resolve("fixture.txt");
        pack.options().save(file);
        assertEquals(Map.of("BLOOM", "true"), PackOptions.load(file));
    }

    @Test
    void rejectsMissingShadersFolder(@TempDir Path temp) throws IOException {
        Files.createDirectories(temp.resolve("NotAPack"));
        assertFalse(ShaderPackSource.looksLikePack(temp.resolve("NotAPack")));
        try {
            ShaderPackSource.open(temp.resolve("NotAPack"));
            throw new AssertionError("expected IOException");
        } catch (IOException expected) {
            assertTrue(expected.getMessage().contains("shaders/"));
        }
    }

    @Test
    void readsTheGamesLanguageOverEnglish() throws Exception {
        ShaderPack english = ShaderPackLoader.load(fixture(), ENV, Map.of());
        assertEquals("Alpha", english.lang().option("A"));
        ShaderPack german = ShaderPackLoader.load(fixture(), ENV, Map.of(), "de_de");
        assertEquals("Alpha (de)", german.lang().option("A"), "lang/de_DE.lang found from the game's code de_de");
        assertEquals("Beta", german.lang().option("B"), "missing in German: English");
        assertEquals("C", german.lang().option("C"), "missing everywhere: the plain name");
    }
}
