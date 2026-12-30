package com.NiceMan9018.AetherionCore.aetherion_core.nativepack;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.NiceMan9018.AetherionCore.aetherion_core.shader.pack.IdMappings;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class NativePackTest {
    private static final Path OVERCLOCKED = Path.of("packs/Overclocked");

    private static final String SMALL = """
            {
              "format": 2,
              "name": "Small",
              "modes": {"plain": {"name": "Small Plain"}, "rich": {"name": "Small Rich", "defines": {"QUALITY": 3, "EXTRA": true}}},
              "options": {"QUALITY": {"values": [1, 2, 3], "default": 2}, "BLOOM": {"values": [true, false]}},
              "targets": {"scene": {"format": "RGBA16F"}, "old": {"format": "RGBA8", "keep": true},
                          "table": {"format": "RGBA16F", "size": [128, 64], "clear": [0, 0.5, 1, 1]}},
              "passes": [{"name": "finish", "stage": "finish", "fragment": "a.frag", "inputs": ["scene", "oldPrevious"], "outputs": ["screen"], "if": "BLOOM"}],
              "materials": {"water": ["water", "#minecraft:ice"], "lamp": ["redstone_lamp[lit=true]", "mod:lamp[lit=true|dim, half=upper]"]},
              "mobs": {"crystal": ["end_crystal"], "fire": ["fireball", "mod:flame"]}
            }
            """;

    private static NativePack load(String manifest, String id, Map<String, String> chosen) throws IOException {
        return NativePack.load(PackFiles.of(Map.of(PackFiles.MANIFEST, manifest)), id, chosen);
    }

    /** Every file the pack names is there with all it includes, and every material can be read. */
    @Test
    void overclockedIsWholeInBothModes() throws IOException {
        org.junit.jupiter.api.Assumptions.assumeTrue(java.nio.file.Files.exists(OVERCLOCKED), "Overclocked has a repository of its own");
        assertTrue(NativePack.isPack(OVERCLOCKED));
        assertEquals(List.of("Overclocked#similarities", "Overclocked#horizons"), NativePack.idsOf(OVERCLOCKED));
        assertEquals("Overclocked Horizons", NativePack.displayName(OVERCLOCKED, "Overclocked#horizons"));
        for (String id : NativePack.idsOf(OVERCLOCKED)) {
            NativePack pack = NativePack.load(OVERCLOCKED, id, Map.of());
            assertEquals(List.of(), pack.warnings());
            List<String> shaders = new ArrayList<>();
            pack.manifest().geometry().values().forEach(program -> shaders.addAll(List.of(program.vertex(), program.fragment())));
            pack.manifest().passes().forEach(pass -> shaders.add(pass.fragment()));
            for (String shader : shaders) {
                assertTrue(new ShaderText(pack.files(), pack.defines()).file(shader).text().contains("void main()"), shader);
            }
            List<String> problems = new ArrayList<>();
            IdMappings materials = pack.materials(problems::add);
            assertEquals(List.of(), problems);
            assertFalse(materials.entries().isEmpty());
            assertFalse(pack.mobs(problems::add).entries().isEmpty());
            assertEquals(List.of(), problems);
        }
    }

    @Test
    void aZipIsAPackWhateverItsSlashes(@TempDir Path folder) throws IOException {
        for (String slash : List.of("/", "\\")) {
            Path file = folder.resolve("Small.zip");
            try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(file))) {
                for (var entry : Map.of(PackFiles.MANIFEST, SMALL, "glsl" + slash + "a.glsl", "float a;").entrySet()) {
                    zip.putNextEntry(new ZipEntry(entry.getKey()));
                    zip.write(entry.getValue().getBytes(StandardCharsets.UTF_8));
                }
            }
            assertTrue(NativePack.isPack(file));
            assertEquals(List.of("Small.zip#plain", "Small.zip#rich"), NativePack.idsOf(file));
            assertEquals("float a;", NativePack.load(file, "Small.zip", Map.of()).files().text("glsl/a.glsl"));
        }
        assertEquals("Small.zip", NativePack.fileOf("Small.zip#rich"));
        assertEquals("Small.zip", NativePack.fileOf("Small.zip"));
    }

    /** Shaders ask with {@code #if}: every mode and switch is there as 1 or 0. */
    @Test
    void definesComeFromModeOptionsAndThePlayer() throws IOException {
        NativePack plain = load(SMALL, "Small", Map.of()); // without a mode: the first
        assertEquals("Small Plain", plain.name());
        assertEquals("1", plain.defines().get("MODE_PLAIN"));
        assertEquals("0", plain.defines().get("MODE_RICH"));
        assertEquals("2", plain.defines().get("QUALITY"));
        assertEquals("1", plain.defines().get("BLOOM"));
        assertNull(plain.defines().get("EXTRA"));
        assertEquals("1u", plain.defines().get("MATERIAL_WATER"));
        assertEquals("2u", plain.defines().get("MATERIAL_LAMP"));

        NativePack rich = load(SMALL, "Small#rich", Map.of("BLOOM", "0"));
        assertEquals("1", rich.defines().get("MODE_RICH"));
        assertEquals("3", rich.defines().get("QUALITY"));
        assertEquals("0", rich.defines().get("BLOOM"));
        assertEquals("1", rich.defines().get("EXTRA"));
        assertEquals("1", load(SMALL, "Small#rich", Map.of("QUALITY", "1")).defines().get("QUALITY"));

        NativePack wrong = load(SMALL, "Small#plain", Map.of("QUALITY", "9"));
        assertEquals("2", wrong.defines().get("QUALITY"));
        assertEquals(1, wrong.warnings().size());
        assertThrows(IOException.class, () -> load(SMALL, "Small#other", Map.of()));
    }

    @Test
    void sunTiltIsANumberOrAnOption() throws IOException {
        NativePack none = load(SMALL, "Small", Map.of());
        assertEquals(0.0F, none.manifest().sunTilt().with(none.defines()));
        NativePack fixed = load(SMALL.replace("\"passes\":", "\"sunTilt\": -25.5, \"passes\":"), "Small", Map.of());
        assertEquals(-25.5F, fixed.manifest().sunTilt().with(fixed.defines()));
        String text = SMALL.replace("\"BLOOM\": {\"values\": [true, false]}", "\"BLOOM\": {\"values\": [true, false]},"
                + "\"PATH\": {\"values\": [-40, 0], \"default\": -40}").replace("\"passes\":", "\"sunTilt\": \"PATH\", \"passes\":");
        NativePack leaning = load(text, "Small", Map.of());
        assertEquals(-40.0F, leaning.manifest().sunTilt().with(leaning.defines()));
        NativePack overhead = load(text, "Small", Map.of("PATH", "0"));
        assertEquals(0.0F, overhead.manifest().sunTilt().with(overhead.defines()));
        assertThrows(IOException.class, () -> load(text.replace("[-40, 0]", "[-40, 90]"), "Small", Map.of()));
        assertThrows(IOException.class, () -> load(text.replace("\"sunTilt\": \"PATH\"", "\"sunTilt\": \"OTHER\""), "Small", Map.of()));
    }

    @Test
    void optionsHaveNamesAndDecideAboutShadows() throws IOException {
        String text = SMALL.replace("\"BLOOM\": {\"values\": [true, false]}", "\"BLOOM\": {\"values\": [true, false]},"
                + "\"DETAIL\": {\"values\": [512, 1024], \"labels\": [\"Low\", \"High\"], \"label\": \"Shadow detail\", \"page\": \"Light\", \"slider\": true}")
                .replace("\"passes\":", "\"shadows\": {\"size\": \"DETAIL\", \"cascades\": [{\"radius\": 24}, {\"radius\": 96, \"if\": \"BLOOM\"}]}, \"passes\":");
        NativePack usual = load(text, "Small#rich", Map.of());
        assertEquals(512, usual.shadows().size());
        assertEquals(2, usual.shadows().cascades().size());
        assertEquals("2", usual.defines().get("SHADOW_CASCADES"));
        NativePack chosen = load(text, "Small#rich", Map.of("DETAIL", "1024", "BLOOM", "0"));
        assertEquals(1024, chosen.shadows().size());
        assertEquals(List.of(24.0F), chosen.shadows().cascades().stream().map(PackManifest.Cascade::radius).toList());
        assertEquals("1024", chosen.defines().get("SHADOW_SIZE"));

        PackManifest.Option bloom = chosen.manifest().options().get(1);
        PackManifest.Option detail = chosen.manifest().options().get(2);
        assertTrue(bloom.toggle());
        assertEquals("BLOOM", bloom.label());
        assertEquals("1", chosen.defaultOf(bloom));
        assertEquals("0", chosen.valueOf(bloom));
        assertEquals("3", chosen.defaultOf(chosen.manifest().options().getFirst())); // this mode's own
        assertEquals("High", detail.labelOf("1024"));
        assertTrue(detail.slider());
        assertEquals("Light", detail.page());
        assertThrows(IOException.class, () -> load(text.replace("[\"Low\", \"High\"]", "[\"Low\"]"), "Small", Map.of()));
        assertThrows(IOException.class, () -> load(text.replace("\"size\": \"DETAIL\"", "\"size\": \"NONE\""), "Small", Map.of()));
        assertThrows(IOException.class, () -> load(text.replace("\"if\": \"BLOOM\"}]", "\"if\": \"NONE\"}]"), "Small", Map.of()));
    }

    @Test
    void passesRunOnConditions() {
        Map<String, String> defines = Map.of("BLOOM", "1", "RAYS", "0");
        assertTrue(PackManifest.holds("", defines, "p"));
        assertTrue(PackManifest.holds("BLOOM", defines, "p"));
        assertFalse(PackManifest.holds("!BLOOM", defines, "p"));
        assertFalse(PackManifest.holds("RAYS", defines, "p"));
        assertTrue(PackManifest.holds("!RAYS", defines, "p"));
        assertThrows(IllegalArgumentException.class, () -> PackManifest.holds("OTHER", defines, "p"));
    }

    @Test
    void targetsAndMaterials() throws IOException {
        NativePack pack = load(SMALL, "Small", Map.of());
        PackManifest.Target table = pack.manifest().targets().get("table");
        assertEquals(128, table.width());
        assertEquals(64, table.height());
        assertFalse(table.fullSize());
        assertEquals(List.of(0.0F, 0.5F, 1.0F, 1.0F), table.clear());
        assertTrue(pack.manifest().targets().get("scene").fullSize());
        assertTrue(pack.manifest().targets().get("scene").linear());

        IdMappings materials = pack.materials(problem -> assertEquals("", problem));
        assertEquals(List.of(new IdMappings.Entry(1, "minecraft", "water", Map.of()),
                new IdMappings.Entry(2, "minecraft", "redstone_lamp", Map.of("lit", Set.of("true"))),
                new IdMappings.Entry(2, "mod", "lamp", Map.of("lit", Set.of("true", "dim"), "half", Set.of("upper")))), materials.entries());
        assertEquals(List.of(new IdMappings.Entry(1, "minecraft", "end_crystal", Map.of()), new IdMappings.Entry(2, "minecraft", "fireball", Map.of()),
                new IdMappings.Entry(2, "mod", "flame", Map.of())), pack.mobs(problem -> assertEquals("", problem)).entries());
        assertEquals("2u", pack.defines().get("MOB_FIRE"));
        assertEquals("2", pack.defines().get("MOB_NAMES"));
        assertNull(NativePack.blockEntry(1, "lamp[lit=true"));
        assertNull(NativePack.blockEntry(1, "lamp[lit]"));
        assertNull(NativePack.blockEntry(1, "mod:"));
    }

    /** A mistake is told with the place it is at, not found out from a black screen. */
    @Test
    void mistakesAreReportedWithTheirPlace() {
        Map<String, String> wrong = Map.of(
                SMALL.replace("\"format\": 2", "\"format\": 0"), "format 0 does not exist",
                SMALL.replace("\"scene\", \"oldPrevious\"", "\"sceen\""), "pass finish: inputs: there is no sceen",
                SMALL.replace("\"scene\", \"oldPrevious\"", "\"scenePrevious\""), "there is no scenePrevious",
                SMALL.replace("[\"screen\"]", "[\"scene\"]"), "pass finish reads scene while drawing into it",
                SMALL.replace("[128, 64]", "[128]"), "targets.table size",
                SMALL.replace("[0, 0.5, 1, 1]", "[0, 1]"), "targets.table clear",
                SMALL.replace("\"scene\": {", "\"depth\": {"), "targets.depth is a name the engine uses itself",
                SMALL.replace("\"default\": 2", "\"default\": 7"), "options.QUALITY default 7",
                SMALL.replace("\"stage\": \"finish\"", "\"stage\": \"later\""), "passes[0] stage later",
                SMALL.replace("\"name\": \"Small\",", ""), "name is missing");
        wrong.forEach((manifest, message) -> {
            IOException e = assertThrows(IOException.class, () -> load(manifest, "Small", Map.of()), message);
            assertTrue(e.getMessage().contains(message), e.getMessage());
        });
    }

    private static final String TABLES = """
            {
              "format": 1,
              "name": "Tables",
              "jitter": true,
              "targets": {"scene": {"format": "RGBA16F"}, "noise": {"format": "R8", "size": [32, 16, 8], "wrap": "repeat"},
                          "waves": {"format": "RGBA16F", "size": [256, 256], "mips": true}},
              "passes": [{"name": "noise", "stage": "setup", "fragment": "a.frag", "outputs": ["noise"]},
                         {"name": "waves", "stage": "setup", "fragment": "a.frag", "inputs": ["noise"], "outputs": ["waves"]},
                         {"name": "more", "stage": "finish", "fragment": "a.frag", "blend": "add", "inputs": ["waves"], "outputs": ["scene"]},
                         {"name": "finish", "stage": "finish", "fragment": "a.frag", "inputs": ["scene"], "outputs": ["screen"]}]
            }
            """;

    /** What a pack computes once, and passes that add to a picture. */
    @Test
    void tablesAndPassesThatAdd() throws IOException {
        PackManifest manifest = load(TABLES, "Tables", Map.of()).manifest();
        assertTrue(manifest.jitter());
        PackManifest.Target noise = manifest.targets().get("noise");
        assertEquals(List.of(32, 16, 8), List.of(noise.width(), noise.height(), noise.depth()));
        assertTrue(noise.table() && noise.repeat() && !noise.mips());
        PackManifest.Target waves = manifest.targets().get("waves");
        assertTrue(waves.table() && waves.mips() && !waves.repeat());
        assertEquals(0, waves.depth());
        assertFalse(manifest.targets().get("scene").table());
        assertEquals(PackManifest.Stage.SETUP, manifest.passes().get(0).stage());
        assertEquals(List.of(PackManifest.Blend.NONE, PackManifest.Blend.ADD),
                List.of(manifest.passes().get(1).blend(), manifest.passes().get(2).blend()));

        Map<String, String> wrong = Map.of(
                TABLES.replace("[32, 16, 8]", "[32, 16, 512]"), "size has to be from 1 to 256 in three dimensions",
                TABLES.replace("\"wrap\": \"repeat\"", "\"wrap\": \"mirror\""), "wrap has to be clamp or repeat",
                TABLES.replace("\"wrap\": \"repeat\"", "\"keep\": true"), "cannot have keep or clear with three dimensions",
                TABLES.replace("\"blend\": \"add\"", "\"blend\": \"multiply\""), "blend has to be none or add",
                TABLES.replace("\"outputs\": [\"waves\"]", "\"outputs\": [\"scene\"]"), "pass waves runs once: scene needs a size",
                TABLES.replace("\"stage\": \"setup\", \"fragment\": \"a.frag\", \"outputs\": [\"noise\"]",
                        "\"stage\": \"start\", \"fragment\": \"a.frag\", \"outputs\": [\"noise\"]"), "which only a setup pass can draw into");
        wrong.forEach((text, message) -> {
            IOException e = assertThrows(IOException.class, () -> load(text, "Tables", Map.of()), message);
            assertTrue(e.getMessage().contains(message), e.getMessage());
        });
    }

    private static final String PORTALS = """
            {
              "format": 1,
              "name": "Portals",
              "targets": {"color": {"format": "RGBA8", "clear": [0, 0, 0, 1]}, "scene": {"format": "RGBA16F"}, "behind": {"format": "RGBA16F"},
                          "half": {"format": "RGBA8", "scale": 0.5}, "smooth": {"format": "RGBA16F", "keep": true}},
              "passes": [{"name": "light", "stage": "lighting", "fragment": "a.frag", "inputs": ["color"], "outputs": ["scene"]},
                         {"name": "copy", "stage": "lighting", "fragment": "a.frag", "inputs": ["scene"], "outputs": ["behind"]},
                         {"name": "over", "stage": "lighting", "if": "portals", "fragment": "a.frag", "inputs": ["behind"], "outputs": ["scene"]},
                         {"name": "rays", "stage": "air", "fragment": "a.frag", "inputs": ["depth"], "outputs": ["half"]},
                         {"name": "even", "stage": "finish", "perWorld": true, "fragment": "a.frag", "inputs": ["scene"], "outputs": ["smooth"]},
                         {"name": "show", "stage": "finish", "fragment": "a.frag", "inputs": ["smooth"], "outputs": ["screen"]}]
            }
            """;

    /** What runs for every world on the screen, and over which of its pixels. */
    @Test
    void passesForWorldsBehindPortals() throws IOException {
        List<PackManifest.Pass> passes = load(PORTALS, "Portals", Map.of()).manifest().passes();
        assertEquals(PackManifest.PORTALS, passes.get(2).condition());
        assertEquals(PackManifest.Stage.AIR, passes.get(3).stage());
        assertEquals(List.of(false, false, false, false, true, false), passes.stream().map(PackManifest.Pass::perWorld).toList());
        String show = "\"inputs\": [\"smooth\"], \"outputs\": [\"screen\"]";
        passes = load(PORTALS.replace(show, "\"perWorld\": true, " + show), "Portals", Map.of()).manifest().passes();
        assertTrue(passes.get(5).perWorld());

        String nine = "\"color\": {\"format\": \"RGBA8\", \"clear\": [0, 0, 0, 1]}";
        StringBuilder many = new StringBuilder(nine);
        for (int i = 1; i < 9; i++) {
            many.append(", ").append(nine.replace("color", "color" + i));
        }
        Map<String, String> wrong = Map.of(
                PORTALS.replace("\"stage\": \"air\"", "\"stage\": \"air\", \"if\": \"portals\""), "pass rays has the condition portals, which is for the stage lighting",
                PORTALS.replace("\"stage\": \"air\"", "\"stage\": \"air\", \"perWorld\": true"), "pass rays has perWorld, which is for the stage finish",
                PORTALS.replace("\"inputs\": [\"behind\"], \"outputs\": [\"scene\"]", "\"inputs\": [\"behind\"], \"outputs\": [\"half\"]"),
                "pass over draws over some pixels only: its outputs need the screen's size",
                PORTALS.replace("\"outputs\": [\"smooth\"]", "\"outputs\": [\"half\"]"), "pass even draws over some pixels only",
                PORTALS.replace(show, show.replace("smooth", "depth")), "pass show draws onto the screen, whose depth it cannot read",
                PORTALS.replace("\"inputs\": [\"behind\"]", "\"inputs\": [\"world\"]"), "pass over: inputs: there is no world",
                PORTALS.replace(nine, many), "9 targets of the screen's size have clear, 8 may");
        wrong.forEach((text, message) -> {
            IOException e = assertThrows(IOException.class, () -> load(text, "Portals", Map.of()), message);
            assertTrue(e.getMessage().contains(message), e.getMessage());
        });
    }

    /** The part of a target that a world behind a portal is drawn in: never less than what shows, never outside. */
    @Test
    void aPortalCoversPartOfAPicture() {
        assertEquals(new WorldView.Part(0, 0, 1920, 1080), WorldView.Part.of(0.0F, 0.0F, 1.0F, 1.0F, 1920, 1080));
        assertEquals(new WorldView.Part(958, 268, 484, 544), WorldView.Part.of(0.5F, 0.25F, 0.75F, 0.75F, 1920, 1080));
        assertEquals(new WorldView.Part(0, 1, 7, 6), WorldView.Part.of(0.05F, 0.5F, 0.6F, 0.6F, 8, 7));
        for (int width : new int[] {1, 15, 960}) {
            WorldView.Part edge = WorldView.Part.of(0.999F, 0.0F, 1.0F, 0.001F, width, 4);
            assertTrue(edge.x() >= 0 && edge.width() > 0 && edge.x() + edge.width() == width, edge.toString());
            assertTrue(edge.y() == 0 && edge.height() > 0 && edge.height() <= 4, edge.toString());
        }
    }

    /** The places within a pixel are spread evenly, and never outside of it. */
    @Test
    void jitterCoversThePixel() {
        int[] quarters = new int[4];
        for (int i = 1; i <= 16; i++) {
            float x = NativePipeline.halton(i, 2);
            float y = NativePipeline.halton(i, 3);
            assertTrue(x > 0.0F && x < 1.0F && y > 0.0F && y < 1.0F);
            quarters[(x < 0.5F ? 0 : 1) + (y < 0.5F ? 0 : 2)]++;
        }
        for (int count : quarters) {
            assertTrue(count >= 3 && count <= 5, () -> java.util.Arrays.toString(quarters));
        }
    }

    /** Sun and moon stay at a right angle to what they turn around, however the pack tilts it. */
    @Test
    void theSunTurnsAroundTheSkysAxis() {
        for (float tilt : new float[] {-40.0F, 0.0F, 25.0F}) {
            org.joml.Vector3f axis = FrameBlock.skyAxis(tilt);
            assertEquals(1.0F, axis.length(), 1.0E-5F);
            for (float time = 0.0F; time < 1.0F; time += 0.05F) {
                org.joml.Vector3f sun = FrameBlock.sunDirection(time, tilt);
                assertEquals(1.0F, sun.length(), 1.0E-5F);
                assertEquals(0.0F, sun.dot(axis), 1.0E-5F);
            }
            assertEquals(Math.cos(Math.toRadians(tilt)), FrameBlock.sunDirection(0.0F, tilt).y, 1.0E-5);
        }
    }

    @Test
    void unknownKeysAreOnlyWarnings() throws IOException {
        assertEquals(1, load(SMALL.replace("\"format\": 2,", "\"format\": 2, \"shadow\": {},"), "Small", Map.of()).warnings().size());
    }

    /** What a later version adds may be anywhere in the file: only its number is read. */
    @Test
    void aPackForALaterVersionSaysSo() throws IOException {
        String later = "\"format\": " + (PackManifest.FORMAT + 1);
        assertTrue(PackManifest.NewerFormat.isCause(assertThrows(IOException.class, () -> load("{" + later + ", \"modes\": 7}", "Small", Map.of()))));
        assertTrue(PackManifest.NewerFormat.isCause(assertThrows(IOException.class, () -> load(SMALL.replace("\"format\": 2", later), "Small", Map.of()))));
        // Packs from before still load; one that names mobs without saying which version it needs is told.
        List<String> warnings = load(SMALL.replace("\"format\": 2", "\"format\": 1"), "Small", Map.of()).warnings();
        assertEquals(1, warnings.size());
        assertTrue(warnings.get(0).contains("mobs need format 2"));
    }
}
