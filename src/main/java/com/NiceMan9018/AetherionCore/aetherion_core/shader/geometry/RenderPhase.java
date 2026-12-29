package com.NiceMan9018.AetherionCore.aetherion_core.shader.geometry;

/**
 * What the world renderer is drawing right now (Phase 4b.5), set by {@code LevelRendererMixin} at
 * vanilla's profiler sections. It picks the pack program for shaders vanilla uses for several
 * things ({@code position_tex} draws the sun in the sky and other textured quads elsewhere) and
 * the value of {@code renderStage}. Render thread only.
 */
public enum RenderPhase {
    /** Outside the world render: nothing is routed to the pack. */
    NONE(0),
    SKY(1),
    TERRAIN_SOLID(8),
    TERRAIN_CUTOUT_MIPPED(9),
    TERRAIN_CUTOUT(10),
    ENTITIES(11),
    BLOCK_ENTITIES(12),
    DESTROY(13),
    OUTLINE(14),
    /** The first-person hand without translucent blocks (4c.2). */
    HAND_SOLID(16),
    TERRAIN_TRANSLUCENT(17),
    TRIPWIRE(18),
    PARTICLES(19),
    /** Particles drawn after the translucent terrain, when the opaque ones were drawn before it (IP.5). */
    PARTICLES_TRANSLUCENT(19),
    CLOUDS(20),
    WEATHER(21),
    WORLD_BORDER(22),
    /** A first-person hand holding a translucent block (4c.2). */
    HAND_TRANSLUCENT(23);

    /** {@code renderStage} value; the pack sees the same numbers as {@code MC_RENDER_STAGE_*} macros. */
    public final int stage;

    RenderPhase(int stage) {
        this.stage = stage;
    }

    private static RenderPhase current = NONE;

    /** {@code MC_RENDER_STAGE_STARS}: a part of the sky with its own {@code renderStage} value. */
    public static final int STARS_STAGE = 6;
    /** While 0 or more, the {@code renderStage} of the next routed draw instead of the phase's. */
    private static int stageOverride = -1;

    public static void overrideStage(int stage) {
        stageOverride = stage;
    }

    /** {@code stage}, or the override while one is set. */
    public static int overridden(int stage) {
        return stageOverride >= 0 ? stageOverride : stage;
    }

    public static RenderPhase current() {
        return current;
    }

    public static void set(RenderPhase phase) {
        if (phase != current && (current == ENTITIES || current == BLOCK_ENTITIES)
                && (com.NiceMan9018.AetherionCore.aetherion_core.shader.pipeline.PackPipelines.routing
                || com.NiceMan9018.AetherionCore.aetherion_core.nativepack.NativePacks.routing)) {
            // Phase 7.3: objects are no longer flushed one by one, and vanilla leaves some batches
            // (banner patterns, sign text, armour trims: fixed buffers) for its last endBatch, after
            // the translucent terrain. Draw them now, with this phase's programs.
            net.minecraft.client.Minecraft.getInstance().renderBuffers().bufferSource().endBatch();
        }
        current = phase;
    }

}
