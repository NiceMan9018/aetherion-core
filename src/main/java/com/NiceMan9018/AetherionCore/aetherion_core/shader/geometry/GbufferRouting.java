package com.NiceMan9018.AetherionCore.aetherion_core.shader.geometry;

import java.util.Map;
import javax.annotation.Nullable;

/**
 * Which pack program draws what vanilla draws (Phase 4b.5): by vanilla core shader name, then by
 * {@link RenderPhase} where one shader serves several things. Programs a pack lacks fall back along
 * {@code ProgramNames} ({@code gbuffers_water} → {@code gbuffers_terrain} → … →
 * {@code gbuffers_basic}). Shaders not listed (GUI, entity outlines, the water mask, which only
 * writes depth) are left to vanilla.
 */
public final class GbufferRouting {
    private static final Map<String, String> BY_SHADER = Map.ofEntries(
            Map.entry("rendertype_solid", "gbuffers_terrain_solid"),
            Map.entry("rendertype_cutout_mipped", "gbuffers_terrain_cutout"),
            Map.entry("rendertype_cutout", "gbuffers_terrain_cutout"),
            Map.entry("rendertype_translucent", "gbuffers_water"),
            Map.entry("rendertype_translucent_moving_block", "gbuffers_water"),
            Map.entry("rendertype_tripwire", "gbuffers_water"),
            Map.entry("rendertype_entity_solid", "gbuffers_entities"),
            Map.entry("rendertype_entity_cutout", "gbuffers_entities"),
            Map.entry("rendertype_entity_cutout_no_cull", "gbuffers_entities"),
            Map.entry("rendertype_entity_cutout_no_cull_z_offset", "gbuffers_entities"),
            Map.entry("rendertype_entity_smooth_cutout", "gbuffers_entities"),
            Map.entry("rendertype_entity_decal", "gbuffers_entities"),
            Map.entry("rendertype_entity_no_outline", "gbuffers_entities"),
            Map.entry("rendertype_entity_alpha", "gbuffers_entities"),
            Map.entry("rendertype_entity_translucent", "gbuffers_entities_translucent"),
            Map.entry("rendertype_entity_translucent_cull", "gbuffers_entities_translucent"),
            Map.entry("rendertype_item_entity_translucent_cull", "gbuffers_entities_translucent"),
            Map.entry("rendertype_armor_cutout_no_cull", "gbuffers_entities"),
            Map.entry("rendertype_breeze_wind", "gbuffers_entities_translucent"),
            Map.entry("rendertype_entity_shadow", "gbuffers_entities"),
            Map.entry("rendertype_text", "gbuffers_entities_translucent"),
            Map.entry("rendertype_text_intensity", "gbuffers_entities_translucent"),
            Map.entry("rendertype_text_see_through", "gbuffers_entities_translucent"),
            Map.entry("rendertype_text_intensity_see_through", "gbuffers_entities_translucent"),
            Map.entry("rendertype_text_background", "gbuffers_entities_translucent"),
            Map.entry("rendertype_text_background_see_through", "gbuffers_entities_translucent"),
            Map.entry("rendertype_eyes", "gbuffers_spidereyes"),
            Map.entry("rendertype_entity_translucent_emissive", "gbuffers_spidereyes"),
            Map.entry("rendertype_energy_swirl", "gbuffers_entities"),
            Map.entry("rendertype_armor_entity_glint", "gbuffers_armor_glint"),
            Map.entry("rendertype_glint", "gbuffers_armor_glint"),
            Map.entry("rendertype_glint_translucent", "gbuffers_armor_glint"),
            Map.entry("rendertype_entity_glint", "gbuffers_armor_glint"),
            Map.entry("rendertype_entity_glint_direct", "gbuffers_armor_glint"),
            Map.entry("rendertype_beacon_beam", "gbuffers_beaconbeam"),
            Map.entry("rendertype_end_portal", "gbuffers_block"),
            Map.entry("rendertype_end_gateway", "gbuffers_block"),
            Map.entry("rendertype_crumbling", "gbuffers_damagedblock"),
            Map.entry("rendertype_lines", "gbuffers_line"),
            Map.entry("rendertype_leash", "gbuffers_basic"),
            Map.entry("rendertype_lightning", "gbuffers_lightning"),
            Map.entry("rendertype_clouds", "gbuffers_clouds"),
            Map.entry("particle", "gbuffers_particles"),
            Map.entry("position_color_lightmap", "gbuffers_textured_lit"),
            Map.entry("position_color_tex_lightmap", "gbuffers_entities_translucent"),
            Map.entry("position", "gbuffers_basic"),
            Map.entry("position_color", "gbuffers_basic"),
            Map.entry("position_tex", "gbuffers_textured"),
            Map.entry("position_tex_color", "gbuffers_textured"));

    private GbufferRouting() {
    }

    /** The pack program for a vanilla shader in a phase, or null to leave the draw to vanilla. */
    @Nullable
    public static String program(String vanillaShader, RenderPhase phase) {
        if (phase == RenderPhase.NONE) {
            return null;
        }
        String program = BY_SHADER.get(vanillaShader);
        if (program == null) {
            return null;
        }
        switch (phase) {
            case SKY -> {
                if (vanillaShader.startsWith("position")) {
                    return vanillaShader.contains("tex") ? "gbuffers_skytextured" : "gbuffers_skybasic";
                }
            }
            case ENTITIES -> {
                if (isBlockLayer(program)) {
                    return "gbuffers_block"; // falling blocks, blocks in minecarts
                }
            }
            case BLOCK_ENTITIES -> {
                if (vanillaShader.startsWith("rendertype_text_background")) {
                    return program;
                }
                if (program.startsWith("gbuffers_entities") || isBlockLayer(program) || program.equals("gbuffers_spidereyes")) {
                    return program.equals("gbuffers_entities_translucent") ? "gbuffers_block_translucent" : "gbuffers_block";
                }
            }
            case HAND_SOLID, HAND_TRANSLUCENT -> {
                if (!program.equals("gbuffers_armor_glint")) {
                    return phase == RenderPhase.HAND_SOLID ? "gbuffers_hand" : "gbuffers_hand_water";
                }
            }
            case PARTICLES_TRANSLUCENT -> {
                if (vanillaShader.equals("particle")) {
                    return "gbuffers_particles_translucent";
                }
            }
            case WEATHER -> {
                if (vanillaShader.equals("particle")) {
                    return "gbuffers_weather";
                }
            }
            default -> {
            }
        }
        return program;
    }

    /** A chunk render type's program; outside the terrain phases its draws are single blocks (IP.5, as Iris). */
    private static boolean isBlockLayer(String program) {
        return program.startsWith("gbuffers_terrain") || program.equals("gbuffers_water");
    }

    /**
     * The shadow pass's program for a vanilla shader (IP.5); names a pack lacks fall back to
     * {@code shadow} along {@code ProgramNames}.
     *
     * @param blockEntities block entities are being drawn, not entities
     */
    public static String shadowProgram(String vanillaShader, boolean blockEntities) {
        return switch (vanillaShader) {
            case "rendertype_solid" -> "shadow_solid";
            case "rendertype_cutout", "rendertype_cutout_mipped" -> "shadow_cutout";
            case "rendertype_translucent", "rendertype_translucent_moving_block", "rendertype_tripwire" -> "shadow_water";
            case "rendertype_lightning" -> "shadow_lightning";
            case "rendertype_energy_swirl", "rendertype_eyes", "rendertype_beacon_beam", "position_color_tex_lightmap" ->
                    "shadow_entities";
            case "rendertype_breeze_wind", "rendertype_armor_cutout_no_cull", "rendertype_item_entity_translucent_cull" ->
                    blockEntities ? "shadow_block" : "shadow_entities";
            default -> vanillaShader.startsWith("rendertype_text") || vanillaShader.contains("glint") ? "shadow_entities"
                    : vanillaShader.startsWith("rendertype_entity_") ? blockEntities ? "shadow_block" : "shadow_entities"
                    : "shadow";
        };
    }

    /** "Discard when alpha is 0" ({@code color.a == 0.0} in vanilla): below the smallest 8-bit step. */
    public static final float ALPHA_NONZERO = 0.5F / 255.0F;

    /**
     * Vanilla's alpha test for a core shader (2026-12-18), as its {@code .fsh} in 1.21.1 discards:
     * the value alpha must reach, or -1 for no test. {@code rendertype_entity_alpha} compares with the
     * vertex alpha in vanilla (the dragon's death fade); 0.1 is used for it here.
     */
    public static float alphaCutoff(String vanillaShader) {
        return switch (vanillaShader) {
            // Vanilla tests cutout_mipped at 0.5; Iris both cutout layers at 0.1 (B21).
            case "rendertype_cutout_mipped", "rendertype_cutout", "rendertype_tripwire", "particle", "position_color_tex_lightmap", "position_tex_color",
                 "rendertype_armor_cutout_no_cull", "rendertype_armor_entity_glint", "rendertype_breeze_wind",
                 "rendertype_clouds", "rendertype_crumbling", "rendertype_energy_swirl", "rendertype_entity_alpha",
                 "rendertype_entity_cutout", "rendertype_entity_cutout_no_cull", "rendertype_entity_cutout_no_cull_z_offset",
                 "rendertype_entity_decal", "rendertype_entity_glint", "rendertype_entity_glint_direct",
                 "rendertype_entity_smooth_cutout", "rendertype_entity_translucent", "rendertype_entity_translucent_cull",
                 "rendertype_entity_translucent_emissive", "rendertype_glint", "rendertype_glint_translucent",
                 "rendertype_item_entity_translucent_cull", "rendertype_text", "rendertype_text_background",
                 "rendertype_text_background_see_through", "rendertype_text_intensity",
                 "rendertype_text_intensity_see_through", "rendertype_text_see_through" -> 0.1F;
            case "position_color", "position_tex" -> ALPHA_NONZERO;
            default -> -1.0F; // solid, entity_solid, translucent terrain, eyes, beacon beam, lines, ...
        };
    }

    /** {@code renderStage} for a draw, refined by the terrain layer when the phase does not say it. */
    public static int stage(String vanillaShader, RenderPhase phase) {
        if (phase == RenderPhase.HAND_SOLID || phase == RenderPhase.HAND_TRANSLUCENT) {
            return phase.stage;
        }
        return switch (vanillaShader) {
            case "rendertype_solid" -> phase == RenderPhase.BLOCK_ENTITIES ? phase.stage : RenderPhase.TERRAIN_SOLID.stage;
            case "rendertype_cutout_mipped" -> RenderPhase.TERRAIN_CUTOUT_MIPPED.stage;
            case "rendertype_cutout" -> RenderPhase.TERRAIN_CUTOUT.stage;
            case "rendertype_translucent" -> RenderPhase.TERRAIN_TRANSLUCENT.stage;
            case "rendertype_tripwire" -> RenderPhase.TRIPWIRE.stage;
            default -> phase.stage;
        };
    }
}
