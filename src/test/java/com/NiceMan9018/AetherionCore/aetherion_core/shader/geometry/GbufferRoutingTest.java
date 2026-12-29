package com.NiceMan9018.AetherionCore.aetherion_core.shader.geometry;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

class GbufferRoutingTest {
    /** IP.5: the programs Iris 1.8.14 picks. */
    @Test
    void programsPerDraw() {
        assertEquals("gbuffers_terrain_solid", GbufferRouting.program("rendertype_solid", RenderPhase.TERRAIN_SOLID));
        assertEquals("gbuffers_terrain_cutout", GbufferRouting.program("rendertype_cutout", RenderPhase.TERRAIN_CUTOUT));
        assertEquals("gbuffers_water", GbufferRouting.program("rendertype_translucent", RenderPhase.TERRAIN_TRANSLUCENT));
        assertEquals("gbuffers_block", GbufferRouting.program("rendertype_solid", RenderPhase.ENTITIES), "a falling block");
        assertEquals("gbuffers_block", GbufferRouting.program("rendertype_translucent_moving_block", RenderPhase.BLOCK_ENTITIES));
        assertEquals("gbuffers_entities_translucent", GbufferRouting.program("rendertype_text", RenderPhase.ENTITIES));
        assertEquals("gbuffers_block_translucent", GbufferRouting.program("rendertype_text", RenderPhase.BLOCK_ENTITIES));
        assertEquals("gbuffers_entities_translucent",
                GbufferRouting.program("rendertype_text_background", RenderPhase.BLOCK_ENTITIES));
        assertEquals("gbuffers_entities", GbufferRouting.program("rendertype_energy_swirl", RenderPhase.ENTITIES));
        assertEquals("gbuffers_block", GbufferRouting.program("rendertype_eyes", RenderPhase.BLOCK_ENTITIES));
        assertEquals("gbuffers_particles", GbufferRouting.program("particle", RenderPhase.PARTICLES));
        assertEquals("gbuffers_particles_translucent", GbufferRouting.program("particle", RenderPhase.PARTICLES_TRANSLUCENT));
        assertEquals("gbuffers_weather", GbufferRouting.program("particle", RenderPhase.WEATHER));
    }

    @Test
    void shadowProgramsPerDraw() {
        assertEquals("shadow_solid", GbufferRouting.shadowProgram("rendertype_solid", false));
        assertEquals("shadow_cutout", GbufferRouting.shadowProgram("rendertype_cutout_mipped", false));
        assertEquals("shadow_water", GbufferRouting.shadowProgram("rendertype_translucent", false));
        assertEquals("shadow_entities", GbufferRouting.shadowProgram("rendertype_entity_cutout", false));
        assertEquals("shadow_block", GbufferRouting.shadowProgram("rendertype_entity_cutout", true));
        assertEquals("shadow_entities", GbufferRouting.shadowProgram("rendertype_text", true));
        assertEquals("shadow_lightning", GbufferRouting.shadowProgram("rendertype_lightning", false));
        assertEquals("shadow", GbufferRouting.shadowProgram("rendertype_lines", false));
    }

    @Test
    void handPhasesRouteToHandPrograms() {
        assertEquals("gbuffers_hand", GbufferRouting.program("rendertype_entity_solid", RenderPhase.HAND_SOLID));
        assertEquals("gbuffers_hand", GbufferRouting.program("rendertype_entity_translucent_cull", RenderPhase.HAND_SOLID));
        assertEquals("gbuffers_hand_water", GbufferRouting.program("rendertype_entity_translucent_cull", RenderPhase.HAND_TRANSLUCENT));
        assertEquals("gbuffers_armor_glint", GbufferRouting.program("rendertype_glint", RenderPhase.HAND_SOLID), "glint keeps its program");
        assertEquals(16, GbufferRouting.stage("rendertype_solid", RenderPhase.HAND_SOLID), "MC_RENDER_STAGE_HAND_SOLID");
        assertEquals(23, GbufferRouting.stage("rendertype_entity_translucent_cull", RenderPhase.HAND_TRANSLUCENT));
    }
}
