package com.NiceMan9018.AetherionCore.aetherion_core.shader.pbr;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.util.List;
import org.junit.jupiter.api.Test;

class PbrTest {
    @Test
    void formatBecomesMacros() {
        assertEquals(List.of("MC_TEXTURE_FORMAT_LAB_PBR", "MC_TEXTURE_FORMAT_LAB_PBR_1_3"), PbrFormat.parse("lab-pbr/1.3").macros());
        assertEquals(List.of("MC_TEXTURE_FORMAT_LAB_PBR"), PbrFormat.parse(" lab-pbr ").macros());
        assertNull(PbrFormat.parse(null));
        assertNull(PbrFormat.parse(""));
        assertNull(PbrFormat.parse("old-pbr/1"));
    }

    @Test
    void mapsAreFoundByFileName() {
        assertEquals("textures/block/stone_n.png", PbrPaths.companion("textures/block/stone.png", PbrPaths.NORMAL));
        assertNull(PbrPaths.companion("dynamic/light_map_1", PbrPaths.NORMAL));
        assertEquals("textures/block/stone.png", PbrPaths.base("textures/block/stone_s.png"));
        assertNull(PbrPaths.base("textures/block/stone.png"));
        assertNull(PbrPaths.base("textures/block/stone_n.png.mcmeta"));
    }

    @Test
    void averagesEachChannel() {
        assertEquals(0xFF402010, PbrMipmaps.average(0xFF804020, 0xFF000000, 0xFF804020, 0xFF000000));
    }

    @Test
    void labPbrKeepsMeaningsApart() {
        // Green: three of iron (230) and one plain reflectance stay iron, not 182.
        assertEquals(230 << 8, PbrMipmaps.labPbrSpecular(230 << 8, 230 << 8, 40 << 8, 230 << 8));
        // Two different metals are not averaged into a third.
        assertEquals(230 << 8, PbrMipmaps.labPbrSpecular(230 << 8, 230 << 8, 232 << 8, 232 << 8));
        // Alpha: 255 is "no emission", so it does not brighten a glowing pixel's neighbours.
        assertEquals(20 << 24, PbrMipmaps.labPbrSpecular(255 << 24, 10 << 24, 20 << 24, 30 << 24));
        // Blue: porosity (up to 64) and scattering (from 65).
        assertEquals(100 << 16, PbrMipmaps.labPbrSpecular(100 << 16, 100 << 16, 100 << 16, 10 << 16));
        // Red (smoothness) is a plain average.
        assertEquals(50, PbrMipmaps.labPbrSpecular(0, 100, 0, 100));
    }
}
