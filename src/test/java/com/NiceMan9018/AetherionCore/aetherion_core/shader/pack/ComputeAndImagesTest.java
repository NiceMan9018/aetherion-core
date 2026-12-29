package com.NiceMan9018.AetherionCore.aetherion_core.shader.pack;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Custom images ({@code image.<name>}) and compute programs ({@code .csh}) as the loader reads them. */
class ComputeAndImagesTest {
    private static final PackEnvironment ENV = PackEnvironment.standard(12101, 450, 450, "Windows 11",
            "NVIDIA Corporation", "NVIDIA GeForce RTX 4050 Laptop GPU/PCIe/SSE2");

    private static final String VSH = "#version 330 compatibility\nvoid main() { gl_Position = vec4(0.0); }\n";
    private static final String FSH = "#version 330 compatibility\nvoid main() { gl_FragData[0] = vec4(1.0); }\n";

    private static String compute(String body) {
        return "#version 430\nlayout (local_size_x = 8, local_size_y = 8, local_size_z = 8) in;\n" + body
                + "\nvoid main() {}\n";
    }

    private static ShaderPack load(Path pack, Map<String, String> options) throws Exception {
        return ShaderPackLoader.load(pack, ENV, options);
    }

    private static void write(Path pack, String file, String text) throws Exception {
        Path path = pack.resolve("shaders").resolve(file);
        Files.createDirectories(path.getParent());
        Files.writeString(path, text);
    }

    /** Complementary Reimagined r5.10.1's declarations (coloured lighting 128, puddles, world-space reflections). */
    @Test
    void parsesComplementaryAndBlissImages() {
        List<String> warnings = new ArrayList<>();
        PackProperties properties = PackProperties.parse("""
                #define COLORED_LIGHTING 128
                image.voxel_img = voxel_sampler red_integer r32ui unsigned_int true false 128 64 128
                image.floodfill_img = floodfill_sampler rgba rgba16f half_float false false 128 64 128
                image.puddle_img = puddle_sampler red_integer r8ui unsigned_int true false 128 128
                image.wsr_img = wsr_sampler red_integer r16ui unsigned_int true false COLORED_LIGHTING 64 COLORED_LIGHTING
                image.imgBlockData = texBlockData RG_INTEGER RG32UI UNSIGNED_INT false false 2048
                image.imgVoxelMask = none RED_INTEGER R16UI UNSIGNED_SHORT true false 64 64 64
                image.half = halfSampler RGBA RGBA8 UNSIGNED_BYTE true true 0.5 0.25
                """, Map.of(), warnings::add);
        // The properties preprocessor keeps #define lines out of the values but not in a macro map: pass it in.
        PackImages images = PackImages.parse(properties, Map.of("COLORED_LIGHTING", "128"), warnings::add);
        assertTrue(warnings.isEmpty(), warnings::toString);
        assertEquals(List.of("voxel_img", "floodfill_img", "puddle_img", "wsr_img", "imgBlockData", "imgVoxelMask", "half"),
                images.all().stream().map(PackImages.Image::name).toList(), "declaration order");

        PackImages.Image voxel = images.byName("voxel_img");
        assertEquals("voxel_sampler", voxel.sampler());
        assertEquals("RED_INTEGER", voxel.pixelFormat());
        assertEquals("R32UI", voxel.internalFormat());
        assertEquals("UNSIGNED_INT", voxel.pixelType());
        assertTrue(voxel.clear());
        assertTrue(voxel.integer());
        assertEquals(3, voxel.dimensions());
        assertArrayEquals(new int[]{128, 64, 128}, new int[]{voxel.width(), voxel.height(), voxel.depth()});
        assertFalse(images.byName("floodfill_img").integer());
        assertFalse(images.byName("floodfill_img").clear());

        assertEquals(2, images.byName("puddle_img").dimensions());
        PackImages.Image wsr = images.byName("wsr_img");
        assertArrayEquals(new int[]{128, 64, 128}, new int[]{wsr.width(), wsr.height(), wsr.depth()}, "macro sizes");
        assertEquals(1, images.byName("imgBlockData").dimensions());
        assertEquals(2048, images.byName("imgBlockData").width());
        assertNull(images.byName("imgVoxelMask").sampler(), "none = no sampler");

        PackImages.Image half = images.byName("half");
        assertTrue(half.relative());
        assertEquals(960, half.width(1920));
        assertEquals(270, half.height(1080));

        assertEquals(1, images.indexOfImage("floodfill_img"));
        assertEquals(1, images.indexOfSampler("floodfill_sampler"));
        assertEquals(-1, images.indexOfSampler("none"));
    }

    @Test
    void rejectsBrokenImagesWithAWarning() {
        List<String> warnings = new ArrayList<>();
        PackProperties properties = PackProperties.parse("""
                image.a = s rgba rgba99 unsigned_byte true false 16 16
                image.b = s rgba rgba8 unsigned_byte true false
                image.c = s rgba rgba8 unsigned_byte true false 1 2 3 4
                image.d = s rgba rgba8 unsigned_byte true false 0 16
                image.e = s rgba rgba8 unsigned_byte true false SIZE 16
                image.f = s rgba rgba8 unsigned_byte true true 0.5
                """, Map.of(), warnings::add);
        PackImages images = PackImages.parse(properties, Map.of(), warnings::add);
        assertTrue(images.isEmpty());
        assertEquals(6, warnings.size(), warnings::toString);
    }

    @Test
    void keepsAtMostSixteenImages() {
        StringBuilder text = new StringBuilder();
        for (int i = 0; i < 18; i++) {
            text.append("image.i").append(i).append(" = s").append(i).append(" rgba rgba8 unsigned_byte false false 4\n");
        }
        List<String> warnings = new ArrayList<>();
        PackImages images = PackImages.parse(PackProperties.parse(text.toString(), Map.of(), warnings::add), Map.of(),
                warnings::add);
        assertEquals(PackImages.MAX_IMAGES, images.all().size());
        assertEquals(2, warnings.size());
    }

    /** Bliss's layout: setup and shadowcomp computes in the dimension folders, with lettered and numbered passes. */
    @Test
    void loadsComputeProgramsByPass(@TempDir Path pack) throws Exception {
        write(pack, "shaders.properties", """
                image.imgLpv1 = texLpv1 RGB RGBA8 BYTE false false 64 64 64
                program.composite_b.enabled = LATE
                program.world0/setup1.enabled = false
                """);
        write(pack, "lib/settings.glsl", "#define LATE\n#ifdef LATE\n#endif\n");
        write(pack, "gbuffers_terrain.vsh", VSH);
        write(pack, "gbuffers_terrain.fsh", FSH);
        write(pack, "composite.vsh", VSH);
        write(pack, "composite.fsh", FSH);
        write(pack, "world0/setup.csh", compute("const ivec3 workGroups = ivec3(6, 6, 1);"));
        write(pack, "world0/setup1.csh", compute(""));
        write(pack, "setup2.csh", compute(""));
        write(pack, "world0/shadowcomp.csh", compute("""
                #include "/lib/settings.glsl"
                #if 0
                const ivec3 workGroups = ivec3(1, 1, 1);
                #else
                const ivec3 workGroups = ivec3(16, 8, 16);
                #endif
                """));
        write(pack, "composite_a.csh", compute("const vec2 workGroupsRender = vec2(0.5, 0.5);"));
        write(pack, "composite_b.csh", compute(""));
        write(pack, "composite_d.csh", compute("")); // after the gap at _c: not read
        write(pack, "deferred3.csh", compute("const ivec3 workGroups = vec3(1, 2);")); // broken: warning, default

        ShaderPack loaded = load(pack, Map.of());
        assertEquals(1, loaded.images().all().size());

        ProgramSet world0 = loaded.programsFor("minecraft:overworld");
        assertEquals("world0", world0.folder(), "a folder with only compute programs is still a dimension folder");
        assertEquals(List.of("setup", "setup2"), world0.computes("setup").stream().map(ComputeSource::name).toList(),
                "setup1 is switched off for world0; setup2 comes from the root");
        ComputeSource setup = world0.computes("setup").get(0);
        assertEquals("world0", setup.folder());
        assertArrayEquals(new int[]{6, 6, 1}, setup.workGroups());
        assertNull(setup.workGroupsRender());

        ComputeSource shadowcomp = world0.computes("shadowcomp").get(0);
        assertArrayEquals(new int[]{16, 8, 16}, shadowcomp.workGroups(), "consts from the active branch only");
        assertTrue(shadowcomp.source().files().contains("lib/settings.glsl"));

        List<ComputeSource> composite = world0.computes("composite");
        assertEquals(List.of("composite_a", "composite_b"), composite.stream().map(ComputeSource::name).toList());
        assertArrayEquals(new float[]{0.5F, 0.5F}, composite.get(0).workGroupsRender());
        assertEquals(List.of("setup", "shadowcomp", "deferred3", "composite"), List.copyOf(world0.computes().keySet()),
                "pipeline order");
        assertNull(world0.computes("deferred3").get(0).workGroups());
        assertTrue(loaded.warnings().stream().anyMatch(w -> w.contains("deferred3.csh") && w.contains("ivec3")),
                loaded.warnings()::toString);

        ProgramSet root = loaded.programsFor("minecraft:the_nether");
        assertEquals(List.of("setup2"), root.computes("setup").stream().map(ComputeSource::name).toList(),
                "the root has its own files only");
        assertTrue(root.computes("shadowcomp").isEmpty());

        ShaderPack noLate = load(pack, Map.of("LATE", "false"));
        assertEquals(List.of("composite_a"),
                noLate.programsFor("minecraft:overworld").computes("composite").stream().map(ComputeSource::name).toList());
    }
}
