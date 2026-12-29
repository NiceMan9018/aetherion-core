package com.NiceMan9018.AetherionCore.aetherion_core.shader.target;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.NiceMan9018.AetherionCore.aetherion_core.shader.pack.PackEnvironment;
import com.NiceMan9018.AetherionCore.aetherion_core.shader.pack.ShaderPack;
import com.NiceMan9018.AetherionCore.aetherion_core.shader.pack.ShaderPackLoader;
import java.nio.file.Path;
import java.util.Map;
import org.junit.jupiter.api.Test;

class TargetSettingsTest {
    private static TargetSettings settings() throws Exception {
        return settings("minecraft:overworld");
    }

    private static TargetSettings settings(String dimension) throws Exception {
        Path fixture = Path.of(TargetSettingsTest.class.getResource("/packs/fixture").toURI());
        ShaderPack pack = ShaderPackLoader.load(fixture, PackEnvironment.of(Map.of("MC_VERSION", "12101")), Map.of());
        return TargetSettings.of(pack.programsFor(dimension), pack.properties());
    }

    @Test
    void mergesFormatsAndUsage() throws Exception {
        TargetSettings s = settings();
        assertEquals("RGBA16F", s.color(0).format.name());
        assertEquals("RGB10_A2", s.color(12).format.name());
        assertTrue(s.color(0).used);
        assertTrue(s.color(1).used, "written by gbuffers_terrain");
        assertTrue(s.color(3).used, "written by composite");
        assertTrue(s.color(4).used, "sampled as gaux1");
        assertFalse(s.color(7).used);
        assertEquals("RGBA8", s.color(7).format.name());
    }

    @Test
    void readsClearsMipmapsAndNoise() throws Exception {
        TargetSettings s = settings();
        assertFalse(s.color(3).clear);
        assertArrayEquals(new float[]{0.5F, 0.25F, 0.0F, 1.0F}, s.color(3).clearColor);
        assertTrue(s.color(3).mipmap);
        assertArrayEquals(new float[]{1, 1, 1, 1}, s.color(1).clearColor, "colortex1 defaults to white");
        assertArrayEquals(new float[]{0, 0, 0, 0}, s.color(2).clearColor);
        assertEquals(128, s.noiseResolution());
    }

    @Test
    void readsSizesAndFlips() throws Exception {
        TargetSettings s = settings();
        assertEquals(960, s.color(4).width(1920));
        assertEquals(540, s.color(4).height(1080));
        assertEquals(64, s.color(5).width(1920));
        assertEquals(32, s.color(5).height(1080));
        assertEquals(1920, s.color(0).width(1920));
        assertTrue(s.flipsAfter("composite", 1, false), "flip.composite.colortex1=true");
        assertTrue(s.flipsAfter("composite", 3, true), "the world-1 override does not apply to the root set");
        assertFalse(settings("minecraft:the_nether").flipsAfter("composite", 3, true), "flip.world-1/composite.colortex3=false");
        assertTrue(s.flipsAfter("composite1", 0, true));
        assertFalse(s.flipsAfter("composite1", 0, false));
    }

    /** B18: which targets a pass reads for real although the stage replaces them with an image. */
    @Test
    void knowsWhatEarlierPassesWrote() throws Exception {
        Path fixture = Path.of(TargetSettingsTest.class.getResource("/packs/fixture").toURI());
        ShaderPack pack = ShaderPackLoader.load(fixture, PackEnvironment.of(Map.of("MC_VERSION", "12101")), Map.of());
        var overworld = pack.programsFor("minecraft:overworld");
        TargetSettings s = TargetSettings.of(overworld, pack.properties());
        assertTrue(s.writtenBefore(overworld, "composite").isEmpty(), "no pass before the first");
        assertTrue(s.writtenBefore(overworld, "composite1").contains(3), "composite writes colortex3");
        assertTrue(s.writtenBefore(overworld, "composite1").contains(1), "flip.composite.colortex1=true");
        assertTrue(s.writtenBefore(overworld, "final").containsAll(s.writtenBefore(overworld, "composite1")));
        assertTrue(s.writtenBefore(overworld, "gbuffers_terrain").isEmpty());
        var nether = pack.programsFor("minecraft:the_nether");
        assertFalse(TargetSettings.of(nether, pack.properties()).writtenBefore(nether, "composite1").contains(3),
                "flip.world-1/composite.colortex3=false");
    }

    @Test
    void parsesVec4() {
        assertArrayEquals(new float[]{1, 2, 3, 4}, TargetSettings.parseVec4("vec4(1.0, 2.0f, 3, 4.0)"));
        assertArrayEquals(new float[]{0.5F, 0.5F, 0.5F, 0.5F}, TargetSettings.parseVec4("vec4(0.5)"));
        assertNull(TargetSettings.parseVec4("vec3(1.0)"));
    }

    @Test
    void knowsFormats() {
        assertTrue(TargetFormat.byName("R32UI").integer());
        assertFalse(TargetFormat.byName("R11F_G11F_B10F").integer());
        assertEquals(TargetFormat.RGBA8, TargetFormat.byName("RGBA"));
        assertNull(TargetFormat.byName("RGBA4096"));
    }

    @Test
    void shadowEntitySettings() throws Exception {
        Path fixture = Path.of(TargetSettingsTest.class.getResource("/packs/fixture").toURI());
        ShaderPack pack = ShaderPackLoader.load(fixture, PackEnvironment.of(Map.of("MC_VERSION", "12101")), Map.of());
        ShadowSettings s = ShadowSettings.of(pack.programsFor("minecraft:overworld"), pack.properties());
        assertFalse(s.entities, "shadowEntities=false");
        assertTrue(s.player, "shadowPlayer=true");
        assertTrue(s.blockEntities, "shadowBlockEntities defaults to true");
    }

    /** 9.2 / IP.4: what {@code shadow.culling} and custom images decide. */
    @Test
    void shadowCullingFollowsPropertiesAndImages() throws Exception {
        Path fixture = Path.of(TargetSettingsTest.class.getResource("/packs/fixture").toURI());
        ShaderPack pack = ShaderPackLoader.load(fixture, PackEnvironment.of(Map.of("MC_VERSION", "12101")), Map.of());
        var programs = pack.programsFor("minecraft:overworld");
        java.util.function.Function<String, ShadowSettings> read = text -> ShadowSettings.of(programs,
                com.NiceMan9018.AetherionCore.aetherion_core.shader.pack.PackProperties.parse(text, Map.of(), w -> {
                }));
        String image = "image.voxel_img = voxel_sampler red_integer r32ui unsigned_int true false 128 64 128\n";
        assertEquals(ShadowSettings.Culling.DEFAULT, read.apply("").culling);
        assertEquals(ShadowSettings.Culling.REVERSED, read.apply("shadow.culling = reversed").culling);
        assertEquals(ShadowSettings.Culling.DISTANCE, read.apply("shadow.culling = false").culling);
        assertEquals(ShadowSettings.Culling.ADVANCED, read.apply("shadow.culling = true").culling);
        assertFalse(read.apply("").voxelizes);
        assertTrue(read.apply(image).voxelizes);
    }

    @Test
    void shadowDistancesAsIris() {
        var normal = ShadowSettings.Culling.DEFAULT;
        float none = Float.POSITIVE_INFINITY;
        assertEquals(new ShadowDistances(none, 0, true), ShadowDistances.of(normal, false, 128, 0, -1, 512), "not set");
        assertEquals(new ShadowDistances(128, 0, true), ShadowDistances.of(normal, false, 128, 0, 1, 512));
        assertEquals(new ShadowDistances(none, 0, true), ShadowDistances.of(normal, false, 192, 0, 1, 160), "past the render distance");
        assertEquals(new ShadowDistances(192, 64, true),
                ShadowDistances.of(ShadowSettings.Culling.REVERSED, true, 192, 64, -1, 160));
        assertEquals(new ShadowDistances(24, 8, true),
                ShadowDistances.of(ShadowSettings.Culling.REVERSED, false, 192, 64, 0.125F, 160), "entities");
        assertEquals(new ShadowDistances(128, 0, false), ShadowDistances.of(normal, true, 128, 0, 1, 512), "voxelizing");
        assertEquals(new ShadowDistances(none, 0, false), ShadowDistances.of(ShadowSettings.Culling.DISTANCE, false, 128, 0, -1, 512));
    }

    @Test
    void readsShadowConstants() {
        assertEquals(1.0F, ShadowSettings.parseFloat("float(1)", -1));
        assertEquals(-1.0F, ShadowSettings.parseFloat("-1.0f", 5));
        assertEquals(5.0F, ShadowSettings.parseFloat("2.0 * 3.0", 5));
    }

    @Test
    void scaledPassViewports() throws Exception {
        TargetSettings s = settings();
        TargetSettings.Viewport bloom = s.viewport("composite1");
        assertEquals(new TargetSettings.Viewport(0.4F, 0.0F, 0.0F), bloom);
        assertEquals(0, bloom.x(1920));
        assertEquals(768, bloom.width(1920));
        assertEquals(432, bloom.height(1080));
        TargetSettings.Viewport offset = s.viewport("deferred");
        assertEquals(480, offset.x(1920), "offsetX 0.25 of the target");
        assertEquals(540, offset.y(1080), "offsetY 0.5");
        assertEquals(960, offset.width(1920));
        assertNull(s.viewport("composite"), "no scale: the whole target");
        assertNull(s.viewport("prepare"), "a scale above 1 is refused");
        assertTrue(s.warnings().stream().anyMatch(w -> w.contains("scale.prepare")), s.warnings().toString());
        assertEquals(0.25F, settings("minecraft:the_nether").viewport("composite1").scale(), "the world-1 form wins there");
    }
}
