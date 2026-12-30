package com.NiceMan9018.AetherionCore.aetherion_core.nativepack;

import com.NiceMan9018.AetherionCore.aetherion_core.shader.geometry.RenderPhase;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import javax.annotation.Nullable;

/**
 * What a draw is, whatever the game calls the shader it wants to use for it. A pack's shaders are compiled once
 * per kind, with {@code DRAW_<KIND>} defined; its manifest may name other shaders for single kinds.
 */
enum DrawKind {
    /** Chunk terrain without water and the like. */
    TERRAIN,
    /** Water, stained glass, tripwire. */
    TRANSLUCENT_TERRAIN,
    /** Mobs, items, chests, falling blocks. */
    ENTITY,
    /** Shines by itself: eyes, beacon beams, energy, lightning. */
    GLOW,
    /** The shimmer over an enchanted item. */
    GLINT,
    /** Cracks in a block. */
    CRUMBLING,
    TEXT,
    PARTICLE,
    /** Rain and snow. */
    WEATHER,
    CLOUDS,
    LINES,
    /** The surface of End portals and gateways. */
    END_PORTAL,
    /** Coloured or textured surfaces without light: leashes, debug shapes, the world border. */
    PLAIN;

    String define() {
        return "DRAW_" + name();
    }

    String key() {
        return name().toLowerCase(Locale.ROOT);
    }

    /** The game's core shaders and what they draw. Not here, so left alone: outlines, the water mask of boats, other mods' shaders. */
    private static final Map<String, DrawKind> OF_SHADER = new LinkedHashMap<>();

    static {
        ENTITY.draws("rendertype_solid", "rendertype_cutout_mipped", "rendertype_cutout", "rendertype_translucent",
                "rendertype_translucent_moving_block", "rendertype_tripwire", "rendertype_entity_solid", "rendertype_entity_cutout",
                "rendertype_entity_cutout_no_cull", "rendertype_entity_cutout_no_cull_z_offset", "rendertype_entity_smooth_cutout",
                "rendertype_entity_translucent", "rendertype_entity_translucent_cull", "rendertype_item_entity_translucent_cull",
                "rendertype_armor_cutout_no_cull", "rendertype_entity_alpha", "rendertype_entity_decal", "rendertype_entity_no_outline",
                "rendertype_breeze_wind");
        PARTICLE.draws("particle");
        GLOW.draws("rendertype_entity_translucent_emissive", "rendertype_eyes", "rendertype_energy_swirl", "rendertype_beacon_beam",
                "rendertype_lightning");
        GLINT.draws("rendertype_armor_entity_glint", "rendertype_entity_glint", "rendertype_entity_glint_direct", "rendertype_glint",
                "rendertype_glint_translucent");
        LINES.draws("rendertype_lines");
        CRUMBLING.draws("rendertype_crumbling");
        TEXT.draws("rendertype_text", "rendertype_text_see_through", "rendertype_text_intensity", "rendertype_text_intensity_see_through");
        CLOUDS.draws("rendertype_clouds");
        END_PORTAL.draws("rendertype_end_portal", "rendertype_end_gateway");
        PLAIN.draws("rendertype_leash", "rendertype_text_background", "rendertype_text_background_see_through", "position",
                "position_color", "position_tex", "position_tex_color", "position_color_lightmap", "position_color_tex_lightmap");
    }

    private void draws(String... shaders) {
        for (String shader : shaders) {
            OF_SHADER.put(shader, this);
        }
    }

    /** All shaders of the game that a pack's take the place of, the ones used most first. */
    static Set<String> shaders() {
        return OF_SHADER.keySet();
    }

    /** The kind for a vanilla core shader in a phase of the frame; null: keep vanilla's. */
    @Nullable
    static DrawKind of(String shader, RenderPhase phase) {
        DrawKind kind = OF_SHADER.get(shader);
        return kind == PARTICLE && phase == RenderPhase.WEATHER ? WEATHER : kind;
    }
}
