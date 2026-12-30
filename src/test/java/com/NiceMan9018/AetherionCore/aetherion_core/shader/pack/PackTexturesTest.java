package com.NiceMan9018.AetherionCore.aetherion_core.shader.pack;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class PackTexturesTest {
    private static final byte[] IMAGE = {(byte) 0x89, 'P', 'N', 'G', 1, 2, 3};

    private static PackTextures read(Path pack, String properties, List<String> warnings) throws Exception {
        Path shaders = pack.resolve("shaders");
        Files.createDirectories(shaders.resolve("lib/textures"));
        Files.write(shaders.resolve("lib/textures/cloud-water.png"), IMAGE);
        Files.writeString(shaders.resolve("lib/textures/cloud-water.png.mcmeta"),
                "{\"texture\": {\"blur\": true, \"clamp\": false}}");
        Files.write(shaders.resolve("lib/textures/noise.png"), IMAGE);
        try (ShaderPackSource source = ShaderPackSource.open(pack)) {
            PackProperties parsed = PackProperties.parse(properties, Map.of(), warnings::add);
            return PackTextures.read(source, parsed, warnings::add);
        }
    }

    /** The directives Complementary Reimagined uses for its water normals, clouds and noise. */
    @Test
    void readsStageCustomAndNoiseTextures(@TempDir Path pack) throws Exception {
        List<String> warnings = new ArrayList<>();
        PackTextures textures = read(pack, """
                texture.noise=lib/textures/noise.png
                texture.deferred.colortex3=lib/textures/cloud-water.png
                texture.gbuffers.gaux4=/lib/textures/cloud-water.png
                customTexture.textureAtlas = minecraft:textures/atlas/blocks.png
                customTexture.cloudWaterTex=lib/textures/cloud-water.png
                """, warnings);
        assertTrue(warnings.isEmpty(), warnings::toString);

        PackTextures.Texture water = textures.lookup("gbuffers", "gaux4");
        assertNotNull(water);
        assertArrayEquals(IMAGE, water.png());
        assertTrue(water.blur(), ".mcmeta blur");
        assertFalse(water.clamp());
        assertSame(water, textures.lookup("gbuffers", "colortex7"), "gaux4 and colortex7 are one buffer");
        assertNull(textures.lookup("composite", "gaux4"), "only the named stage");
        assertNull(textures.lookup("gbuffers", "colortex3"), "colortex3 is overridden in deferred only");
        assertNotNull(textures.lookup("deferred", "colortex3"));
        assertNull(textures.lookup("deferred", "colortex3", java.util.Set.of(3)), "an earlier deferred pass wrote it");
        assertNull(textures.lookup("gbuffers", "gaux4", java.util.Set.of(7)), "also by its old name");
        assertNotNull(textures.lookup("deferred", "colortex3", java.util.Set.of(4)));

        PackTextures.Texture atlas = textures.lookup("composite", "textureAtlas");
        assertNotNull(atlas, "custom textures are in every stage");
        assertEquals("minecraft:textures/atlas/blocks.png", atlas.resource());
        assertNull(atlas.png());
        assertNotNull(textures.lookup("gbuffers", "cloudWaterTex"));

        PackTextures.Texture noise = textures.lookup("deferred", "noisetex");
        assertNotNull(noise);
        assertFalse(noise.blur(), "no .mcmeta: nearest");
    }

    @Test
    void reportsWhatItCannotUse(@TempDir Path pack) throws Exception {
        List<String> warnings = new ArrayList<>();
        PackTextures textures = read(pack, """
                texture.gbuffers.gaux1=lib/textures/missing.png
                texture.weather.colortex1=lib/textures/noise.png
                customTexture.volume=lib/textures/noise.bin TEXTURE_3D RGBA8 64 64 64 RGBA UNSIGNED_BYTE
                customTexture.short=lib/textures/noise.png TEXTURE_3D R8 2 2 2 RED UNSIGNED_BYTE
                texture.composite.colortex5=../outside.png
                """, warnings);
        assertTrue(textures.isEmpty());
        assertEquals(5, warnings.size(), warnings::toString);
        assertTrue(warnings.stream().anyMatch(w -> w.contains("not found")));
        assertTrue(warnings.stream().anyMatch(w -> w.contains("unknown texture stage 'weather'")));
        assertTrue(warnings.stream().anyMatch(w -> w.contains("raw texture") && w.contains("not 7 bytes")));
    }

    /** Photon: a volume and a buffer of the same name, told apart by the sampler's type. */
    @Test
    void readsRawTextures(@TempDir Path pack) throws Exception {
        List<String> warnings = new ArrayList<>();
        PackTextures textures = read(pack, """
                texture.deferred.colortex6.1 = lib/textures/noise.png TEXTURE_3D R8 7 1 1 RED UNSIGNED_BYTE
                texture.deferred.colortex6.2 = lib/textures/noise.png
                customTexture.ramp = lib/textures/cloud-water.png TEXTURE_1D r8 7 red unsigned_byte
                """, warnings);
        assertTrue(warnings.isEmpty(), warnings::toString);
        PackTextures.Texture volume = textures.lookup("deferred", "colortex6", java.util.Set.of(6), 3);
        assertNotNull(volume, "a volume is never what an earlier pass wrote");
        assertEquals("R8", volume.raw().internalFormat());
        assertEquals(7, volume.raw().width());
        assertNull(volume.png());
        assertTrue(volume.blur() && volume.clamp(), "raw textures are smooth and end at their edge by default");
        assertNotNull(textures.lookup("deferred", "colortex6").png());
        assertNull(textures.lookup("deferred", "colortex6", java.util.Set.of(6)));
        assertNull(textures.lookup("composite", "colortex6", java.util.Set.of(), 3));
        assertNull(textures.lookup("deferred", "ramp"), "no sampler2D");
        assertFalse(textures.lookup("deferred", "ramp", java.util.Set.of(), 1).clamp(), ".mcmeta");
    }

    @Test
    void packWithoutDirectivesHasNone(@TempDir Path pack) throws Exception {
        assertSame(PackTextures.NONE, read(pack, "sun=false\n", new ArrayList<>()));
    }
}
