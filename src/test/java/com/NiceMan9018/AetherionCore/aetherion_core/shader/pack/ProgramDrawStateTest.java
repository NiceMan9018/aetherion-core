package com.NiceMan9018.AetherionCore.aetherion_core.shader.pack;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.NiceMan9018.AetherionCore.aetherion_core.shader.ParticleOrdering;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** Phase 4b.5c: {@code blend.*} and {@code alphaTest.*} of geometry programs. */
class ProgramDrawStateTest {
    private static PackProperties properties(String text) {
        return PackProperties.parse(text, Map.of(), w -> {
        });
    }

    @Test
    void blendFactorsPerTargetOffAndAlphaTest() {
        PackProperties p = properties("""
                blend.gbuffers_water=SRC_ALPHA ONE_MINUS_SRC_ALPHA ONE ONE_MINUS_SRC_ALPHA
                blend.gbuffers_weather.colortex12=off
                blend.gbuffers_textured.gaux1=off
                blend.gbuffers_hand=off
                alphaTest.gbuffers_water=GREATER 0.0001
                alphaTest.gbuffers_skybasic=false
                """);
        List<String> warnings = new ArrayList<>();
        ProgramDrawState water = ProgramDrawState.of(p, "gbuffers_water", warnings::add);
        assertArrayEquals(new int[]{0x0302, 0x0303, 1, 0x0303}, water.blend());
        assertEquals(0.0001F, water.alphaTestRef());
        assertTrue(water.changesBlend());

        assertEquals(Set.of(12), ProgramDrawState.of(p, "gbuffers_weather", warnings::add).offTargets());
        assertEquals(Set.of(4), ProgramDrawState.of(p, "gbuffers_textured", warnings::add).offTargets());
        assertSame(ProgramDrawState.OFF, ProgramDrawState.of(p, "gbuffers_hand", warnings::add).blend());
        assertEquals(0.0F, ProgramDrawState.of(p, "gbuffers_skybasic", warnings::add).alphaTestRef());

        ProgramDrawState none = ProgramDrawState.of(p, "gbuffers_terrain", warnings::add);
        assertSame(ProgramDrawState.DEFAULT, none);
        assertFalse(none.changesBlend());
        assertTrue(warnings.isEmpty(), warnings.toString());
    }

    @Test
    void aTargetCanBlendItsOwnWay() {
        List<String> warnings = new ArrayList<>();
        ProgramDrawState water = ProgramDrawState.of(properties("""
                blend.gbuffers_water=off
                blend.gbuffers_water.colortex13=ONE ONE_MINUS_SRC_ALPHA ONE ONE_MINUS_SRC_ALPHA
                """), "gbuffers_water", warnings::add);
        assertSame(ProgramDrawState.OFF, water.blend());
        assertArrayEquals(new int[]{1, 0x0303, 1, 0x0303}, water.targetBlends().get(13));
        assertTrue(water.changesBlend());
        assertTrue(warnings.isEmpty(), warnings.toString());
    }

    /** IP.5: Iris's defaults for programs without a blend line; the pack's line wins. */
    @Test
    void defaultBlending() {
        List<String> warnings = new ArrayList<>();
        PackProperties none = properties("");
        assertSame(ProgramDrawState.OFF, ProgramDrawState.of(none, "shadow", warnings::add).blend());
        assertSame(ProgramDrawState.OFF, ProgramDrawState.of(none, "shadow_water", warnings::add).blend());
        assertArrayEquals(new int[]{0x0302, 1, 0, 1}, ProgramDrawState.of(none, "gbuffers_spidereyes", warnings::add).blend());
        assertArrayEquals(new int[]{1, 0, 1, 0},
                ProgramDrawState.of(properties("blend.shadow=ONE ZERO ONE ZERO"), "shadow", warnings::add).blend());
        assertTrue(warnings.isEmpty(), warnings.toString());
    }

    @Test
    void shadowProgramsFallBack() {
        assertEquals("shadow", ProgramNames.fallback("shadow_water"));
        assertEquals("shadow_entities", ProgramNames.fallback("shadow_lightning"));
        assertEquals("shadow", ProgramNames.fallback("shadow_block"));
        assertNull(ProgramNames.fallback("shadow"));
        assertEquals("gbuffers_terrain", ProgramNames.fallback("gbuffers_terrain_cutout"));
    }

    @Test
    void particleOrdering() {
        assertSame(ParticleOrdering.AFTER, ParticleOrdering.of(properties(""), true));
        assertSame(ParticleOrdering.MIXED, ParticleOrdering.of(properties(""), false));
        assertSame(ParticleOrdering.BEFORE, ParticleOrdering.of(properties("particles.before.deferred=true"), true));
        assertSame(ParticleOrdering.MIXED,
                ParticleOrdering.of(properties("particles.ordering=mixed\nparticles.before.deferred=true"), true), "as AstraLex");
        assertSame(ParticleOrdering.MIXED, ParticleOrdering.of(properties("separateEntityDraws=true"), true), "as Bliss");
        assertSame(ParticleOrdering.AFTER, ParticleOrdering.of(properties("particles.ordering = after"), false));
        assertSame(ParticleOrdering.AFTER, ParticleOrdering.of(properties("particles.ordering=nonsense"), true));
    }

    @Test
    void badValuesAreReported() {
        List<String> warnings = new ArrayList<>();
        ProgramDrawState state = ProgramDrawState.of(properties("""
                blend.gbuffers_water=SRC_ALPHA NOPE ONE ZERO
                blend.gbuffers_water.colortex99=off
                alphaTest.gbuffers_water=LESS 0.5
                """), "gbuffers_water", warnings::add);
        assertNull(state.blend());
        assertNull(state.alphaTestRef());
        assertEquals(3, warnings.size(), warnings.toString());
    }
}
