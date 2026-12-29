package com.NiceMan9018.AetherionCore.aetherion_core.shader.pack;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import javax.annotation.Nullable;

/**
 * The program names a pack may provide, by stage, and the geometry fallbacks (a pack without
 * {@code gbuffers_water} draws water with {@code gbuffers_terrain}, and so on down to
 * {@code gbuffers_basic}). Taken from the public pack-format documentation.
 */
public final class ProgramNames {
    public enum Stage {
        /** Shadow map geometry. */
        SHADOW,
        /** Full-screen passes after the shadow map. */
        SHADOWCOMP,
        /** Full-screen passes before the G-buffer is drawn. */
        PREPARE,
        /** Scene geometry into the G-buffer. */
        GBUFFERS,
        /** Distant Horizons' geometry (IP.6): only in sets loaded with {@code DISTANT_HORIZONS} defined. */
        DISTANT_HORIZONS,
        /** Full-screen passes after opaque geometry, before translucents. */
        DEFERRED,
        /** Full-screen passes after all geometry. */
        COMPOSITE,
        /** Last full-screen pass, to the screen. */
        FINAL
    }

    /** Name → fallback (null = none). Insertion order is a sensible display order. */
    private static final Map<String, String> GBUFFERS = new LinkedHashMap<>();
    /** The shadow pass's programs, the same way (IP.5). */
    private static final Map<String, String> SHADOWS = new LinkedHashMap<>();
    /** Distant Horizons' programs, the same way (IP.6). */
    private static final Map<String, String> DISTANT = new LinkedHashMap<>();
    private static final Map<String, Stage> STAGES = new LinkedHashMap<>();
    private static final List<String> ALL;

    static {
        gbuffer("gbuffers_basic", null);
        gbuffer("gbuffers_line", "gbuffers_basic");
        gbuffer("gbuffers_textured", "gbuffers_basic");
        gbuffer("gbuffers_textured_lit", "gbuffers_textured");
        gbuffer("gbuffers_skybasic", "gbuffers_basic");
        gbuffer("gbuffers_skytextured", "gbuffers_textured");
        gbuffer("gbuffers_clouds", "gbuffers_textured");
        gbuffer("gbuffers_terrain", "gbuffers_textured_lit");
        gbuffer("gbuffers_terrain_solid", "gbuffers_terrain");
        gbuffer("gbuffers_terrain_cutout", "gbuffers_terrain");
        gbuffer("gbuffers_damagedblock", "gbuffers_terrain");
        gbuffer("gbuffers_block", "gbuffers_terrain");
        gbuffer("gbuffers_block_translucent", "gbuffers_block");
        gbuffer("gbuffers_beaconbeam", "gbuffers_textured");
        gbuffer("gbuffers_entities", "gbuffers_textured_lit");
        gbuffer("gbuffers_entities_translucent", "gbuffers_entities");
        gbuffer("gbuffers_entities_glowing", "gbuffers_entities");
        gbuffer("gbuffers_lightning", "gbuffers_entities");
        gbuffer("gbuffers_armor_glint", "gbuffers_textured");
        gbuffer("gbuffers_spidereyes", "gbuffers_textured");
        gbuffer("gbuffers_hand", "gbuffers_textured_lit");
        gbuffer("gbuffers_weather", "gbuffers_textured_lit");
        gbuffer("gbuffers_particles", "gbuffers_textured_lit");
        gbuffer("gbuffers_particles_translucent", "gbuffers_particles");
        gbuffer("gbuffers_water", "gbuffers_terrain");
        gbuffer("gbuffers_hand_water", "gbuffers_hand");

        List<String> all = new ArrayList<>();
        SHADOWS.put("shadow", null);
        SHADOWS.put("shadow_solid", "shadow");
        SHADOWS.put("shadow_cutout", "shadow");
        SHADOWS.put("shadow_water", "shadow");
        SHADOWS.put("shadow_entities", "shadow");
        SHADOWS.put("shadow_lightning", "shadow_entities");
        SHADOWS.put("shadow_block", "shadow");
        SHADOWS.keySet().forEach(name -> STAGES.put(name, Stage.SHADOW));
        all.addAll(SHADOWS.keySet());
        numbered(all, "shadowcomp", Stage.SHADOWCOMP);
        numbered(all, "prepare", Stage.PREPARE);
        all.addAll(GBUFFERS.keySet());
        DISTANT.put("dh_terrain", null);
        DISTANT.put("dh_water", "dh_terrain");
        DISTANT.put("dh_generic", "dh_terrain");
        DISTANT.put("dh_shadow", null);
        DISTANT.keySet().forEach(name -> STAGES.put(name, Stage.DISTANT_HORIZONS));
        all.addAll(DISTANT.keySet());
        numbered(all, "deferred", Stage.DEFERRED);
        numbered(all, "composite", Stage.COMPOSITE);
        STAGES.put("final", Stage.FINAL);
        all.add("final");
        ALL = Collections.unmodifiableList(all);
    }

    private ProgramNames() {
    }

    private static void gbuffer(String name, @Nullable String fallback) {
        GBUFFERS.put(name, fallback);
        STAGES.put(name, Stage.GBUFFERS);
    }

    /** {@code prefix}, {@code prefix1} … {@code prefix99}, in execution order. */
    private static void numbered(List<String> all, String prefix, Stage stage) {
        for (int i = 0; i < 100; i++) {
            String name = i == 0 ? prefix : prefix + i;
            STAGES.put(name, stage);
            all.add(name);
        }
    }

    /** Every program name, in pipeline order. */
    public static List<String> all() {
        return ALL;
    }

    @Nullable
    public static Stage stage(String name) {
        return STAGES.get(name);
    }

    @Nullable
    public static String fallback(String name) {
        String fallback = GBUFFERS.get(name);
        if (fallback == null) {
            fallback = SHADOWS.get(name);
        }
        return fallback != null ? fallback : DISTANT.get(name);
    }

    public static boolean isGbuffers(String name) {
        return GBUFFERS.containsKey(name);
    }
}
