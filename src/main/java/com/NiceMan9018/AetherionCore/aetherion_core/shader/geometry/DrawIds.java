package com.NiceMan9018.AetherionCore.aetherion_core.shader.geometry;

import com.NiceMan9018.AetherionCore.aetherion_core.nativepack.NativePacks;
import com.NiceMan9018.AetherionCore.aetherion_core.material.PackIds;
import com.NiceMan9018.AetherionCore.aetherion_core.shader.pipeline.PackPipelines;
import com.NiceMan9018.AetherionCore.aetherion_core.shader.uniform.UniformValues;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.BlockEntity;

/**
 * {@code entityId}, {@code blockEntityId}, {@code currentRenderedItemId} and {@code entityColor}
 * of the entity, block entity or item being drawn (Phase 4b.5c), per vertex since Phase 7.3.
 *
 * <p>Vanilla batches entity vertices by render type and draws them later, so a per-draw uniform
 * would only see the last entity. Until 7.3 the buffer source was flushed around every object; now
 * each {@code BufferBuilder} opened while a pack draws the world records at which vertex the ids
 * change ({@link DrawIdRuns}), and the draw gets them as a vertex attribute
 * ({@code GlslPatcher.DRAW_IDS_LOCATION}). Draws without recorded ids get the current ids as the
 * attribute's constant value ({@link #applyConstant}). Render thread.
 */
public final class DrawIds {
    /**
     * The id while no entity, block entity or item is being drawn, as in Iris; -1 is one the pack does not
     * list. Packs tell them apart: Complementary's mob materials need {@code currentRenderedItemId == 0}.
     */
    public static final int NONE = 0;

    private static int entity = NONE;
    private static int blockEntity = NONE;
    private static int item = NONE;
    /** {@code entityColor} as RGBA8, red in the top byte. */
    private static int color;

    private DrawIds() {
    }

    /** Whether builders record runs: while a pack routes the world's draws. */
    public static boolean recording() {
        return PackPipelines.routing || NativePacks.namesMobs();
    }

    public static int entity() {
        return entity;
    }

    public static int blockEntity() {
        return blockEntity;
    }

    public static int item() {
        return item;
    }

    public static int color() {
        return color;
    }

    private static boolean active(RenderPhase phase) {
        return PackPipelines.routing && RenderPhase.current() == phase;
    }

    public static void beginEntity(Entity entity) {
        if (NativePacks.namesMobs()) {
            setEntity(PackIds.entity(entity), 0);
            return;
        }
        if (!active(RenderPhase.ENTITIES)) {
            return;
        }
        boolean hurt = entity instanceof LivingEntity living && (living.hurtTime > 0 || living.deathTime > 0);
        // Vanilla's overlay tint for a hurt mob (OverlayTexture: red at about 30 %).
        setEntity(PackIds.entity(entity), hurt ? packColor(1.0F, 0.0F, 0.0F, 0.3F) : 0);
    }

    public static void endEntity() {
        if (NativePacks.namesMobs()) {
            setEntity(NONE, 0);
            return;
        }
        if (!active(RenderPhase.ENTITIES)) {
            return;
        }
        setEntity(NONE, 0);
    }

    /** The entity drawn into the shadow map (the shadow pass runs with the phase unset). */
    public static void setEntity(int id, int packedColor) {
        entity = id;
        color = packedColor;
        UniformValues v = PackPipelines.values();
        v.entityId = id;
        v.entityColor[0] = ((packedColor >>> 24) & 255) / 255.0F;
        v.entityColor[1] = ((packedColor >>> 16) & 255) / 255.0F;
        v.entityColor[2] = ((packedColor >>> 8) & 255) / 255.0F;
        v.entityColor[3] = (packedColor & 255) / 255.0F;
        DrawIdRuns.markOpen();
    }

    public static void beginBlockEntity(BlockEntity blockEntity) {
        if (!active(RenderPhase.BLOCK_ENTITIES)) {
            return;
        }
        setBlockEntity(PackIds.blockEntity(blockEntity.getBlockState()));
    }

    public static void endBlockEntity() {
        if (!active(RenderPhase.BLOCK_ENTITIES)) {
            return;
        }
        setBlockEntity(NONE);
    }

    /** Also called by the shadow pass, which runs with the phase unset. */
    public static void setBlockEntity(int id) {
        blockEntity = id;
        PackPipelines.values().blockEntityId = id;
        DrawIdRuns.markOpen();
    }

    /** An item drawn in the world (item entities, item frames, held by mobs); nested in an entity. */
    public static void beginItem(ItemStack stack) {
        if (!PackPipelines.routing || RenderPhase.current() == RenderPhase.NONE) {
            return;
        }
        setItem(PackIds.item(stack));
    }

    public static void endItem() {
        if (!PackPipelines.routing || RenderPhase.current() == RenderPhase.NONE) {
            return;
        }
        setItem(NONE);
    }

    private static void setItem(int id) {
        item = id;
        PackPipelines.values().currentRenderedItemId = id;
        DrawIdRuns.markOpen();
    }

    public static int packColor(float r, float g, float b, float a) {
        return Math.round(r * 255.0F) << 24 | Math.round(g * 255.0F) << 16 | Math.round(b * 255.0F) << 8 | Math.round(a * 255.0F);
    }

    private static boolean overridden;
    private static final int[] OVERRIDE = new int[4];

    /** The next draw's vertices all have these recorded ids, until {@link #endOverride}. */
    static void overrideConstant(int entity, int blockEntity, int item, int color) {
        overridden = true;
        OVERRIDE[0] = entity;
        OVERRIDE[1] = blockEntity;
        OVERRIDE[2] = item;
        OVERRIDE[3] = color;
    }

    static void endOverride() {
        overridden = false;
    }

    /**
     * The attribute's value for a draw without ids per vertex: the ones all its vertices were recorded
     * with, or the current ids when none were recorded.
     */
    public static void applyConstant() {
        if (overridden) {
            org.lwjgl.opengl.GL30C.glVertexAttribI4i(com.NiceMan9018.AetherionCore.aetherion_core.shader.glsl.GlslPatcher.DRAW_IDS_LOCATION,
                    OVERRIDE[0], OVERRIDE[1], OVERRIDE[2], OVERRIDE[3]);
            return;
        }
        org.lwjgl.opengl.GL30C.glVertexAttribI4i(com.NiceMan9018.AetherionCore.aetherion_core.shader.glsl.GlslPatcher.DRAW_IDS_LOCATION,
                entity, blockEntity, item, color);
    }
}
