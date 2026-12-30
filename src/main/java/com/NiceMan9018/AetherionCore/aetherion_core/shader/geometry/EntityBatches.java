package com.NiceMan9018.AetherionCore.aetherion_core.shader.geometry;

import com.NiceMan9018.AetherionCore.aetherion_core.AetherionConfig;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.MeshData;
import com.mojang.blaze3d.vertex.VertexConsumer;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import it.unimi.dsi.fastutil.objects.Reference2ObjectOpenHashMap;
import javax.annotation.Nullable;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;

/**
 * Mobs of the main view, drawn together. Vanilla's buffer source holds one render type besides its fixed
 * ones, so every change of texture ends a batch: a crowd costs several draws per mob. Here everything the
 * entity loop asks for goes into one buffer per <em>render type and layer</em>, drawn when vanilla ends the
 * loop's last batch.
 *
 * <p>The layer is how many times the entity changed its render type before. Layers are drawn in order, so
 * what one entity draws over itself on the very same surface (a villager's clothes, a horse's markings) ends
 * up in the order it asked for. Between entities the depth buffer decides; so opaque types come first, then
 * what blends and is sorted by distance (now across entities), then the round shadows. An opaque type an entity
 * asks for after a blended one stays behind it. What blends without being sorted (name tags, glint) comes last and
 * keeps the order it was asked for: only neighbours of the same type are joined.
 *
 * <p>What cannot wait is drawn at once, everything collected before it: strips and fans, a batch a mod ends
 * itself, and anything drawn with a shader colour set (a mod tints its own entity that way). Render thread.
 */
public final class EntityBatches {
    /** An entity with more changes than this draws what was collected and starts over. */
    private static final int MAX_LAYERS = 24;
    private static final int OPAQUE = 0, BLENDED = 1, SHADOW = 2, ORDERED = 3, ALONE = 4;
    /** Batches of the ordered class before everything collected is drawn. */
    private static final int MAX_ORDERED = 256;
    private static final int SLOTS = ORDERED * MAX_LAYERS + MAX_ORDERED;
    private static final int INITIAL_BYTES = 16 * 1024;
    /** A group's buffer is freed after this many frames without use. */
    private static final int IDLE_FRAMES = 600;

    /** Implemented by the buffer source (mixin): draws one finished batch as vanilla does. */
    public interface Source {
        EntityBatches aetherion$batches();
    }

    private static final class Group {
        final RenderType type;
        final ByteBufferBuilder memory = new ByteBufferBuilder(INITIAL_BYTES);
        @Nullable
        BufferBuilder builder;
        int lastUsed;

        Group(RenderType type) {
            this.type = type;
        }
    }

    private static final class Kind {
        final int order;
        final Group[] groups;

        Kind(int order) {
            this.order = order;
            this.groups = new Group[order == ORDERED ? SLOTS : ORDERED * MAX_LAYERS];
        }
    }

    /** Batches drawn here, and how often the entities changed their render type (vanilla's batches); for tests. */
    public static long draws;
    public static long changes;

    private final Reference2ObjectOpenHashMap<RenderType, Kind> kinds = new Reference2ObjectOpenHashMap<>();
    /** Started groups per class and layer, in the order they were first asked for. */
    @SuppressWarnings("unchecked")
    private final ObjectArrayList<Group>[] started = new ObjectArrayList[SLOTS];
    private boolean active;
    private boolean drawing;
    private int pending;
    private int layer = -1;
    private int ordered = -1;
    @Nullable
    private RenderType lastOrdered;
    private boolean blended;
    @Nullable
    private Group current;
    private int frame;

    public EntityBatches() {
        for (int i = 0; i < started.length; i++) {
            started[i] = new ObjectArrayList<>();
        }
    }

    /** The next entity of the main view's loop. */
    public static void beginEntity(MultiBufferSource.BufferSource source) {
        // Only vanilla's own source: another mod's has its own batching.
        if (AetherionConfig.batchEntities && source.getClass() == MultiBufferSource.BufferSource.class) {
            EntityBatches batches = ((Source) source).aetherion$batches();
            batches.active = true;
            batches.layer = -1;
            batches.blended = false;
            batches.current = null;
        }
    }

    /** The buffer to write into, or null when vanilla's way has to be used. */
    @Nullable
    public VertexConsumer buffer(RenderType type) {
        if (!active || drawing) {
            return null;
        }
        Group group = current;
        if (group != null && group.type == type && group.builder != null && !tinted()) {
            return group.builder;
        }
        Kind kind = kinds.get(type);
        if (kind == null) {
            kind = new Kind(classify(type));
            kinds.put(type, kind);
        }
        if (kind.order == ALONE || tinted()) {
            draw();
            return null;
        }
        if (++layer >= MAX_LAYERS) {
            draw();
            layer = 0;
        }
        changes++;
        blended |= kind.order == BLENDED;
        int slot;
        if (kind.order == ORDERED) {
            if (type != lastOrdered && ++ordered >= MAX_ORDERED) {
                draw();
                layer = 0;
                ordered = 0;
            }
            lastOrdered = type;
            slot = ORDERED * MAX_LAYERS + ordered;
        } else {
            slot = (kind.order == OPAQUE && blended ? BLENDED : kind.order) * MAX_LAYERS + layer;
        }
        group = kind.groups[slot];
        if (group == null) {
            group = kind.groups[slot] = new Group(type);
        }
        if (group.builder == null) {
            group.builder = com.NiceMan9018.AetherionCore.aetherion_core.gpu.vertex.FastQuadWriter.opened(
                    new BufferBuilder(group.memory, type.mode(), type.format()), type);
            group.lastUsed = frame;
            started[slot].add(group);
            pending++;
        }
        current = group;
        return group.builder;
    }

    /** Vanilla ends the loop's last batch. */
    public void endLoop() {
        if (active && !drawing) {
            draw();
            active = false;
            if (++frame % IDLE_FRAMES == 0) {
                freeIdle();
            }
        }
    }

    /** Draws everything collected so far, in order. */
    public void draw() {
        if (pending == 0 || drawing) {
            return;
        }
        drawing = true;
        current = null;
        ordered = -1;
        lastOrdered = null;
        float[] tint = RenderSystem.getShaderColor();
        float r = tint[0], g = tint[1], b = tint[2], a = tint[3];
        boolean tinted = tinted();
        if (tinted) {
            RenderSystem.setShaderColor(1.0F, 1.0F, 1.0F, 1.0F); // it is for what comes next
        }
        try {
            for (ObjectArrayList<Group> list : started) {
                for (int i = 0, n = list.size(); i < n; i++) {
                    Group group = list.get(i);
                    BufferBuilder builder = group.builder;
                    group.builder = null;
                    MeshData mesh = builder.build();
                    if (mesh != null) {
                        if (group.type.sortOnUpload()) {
                            mesh.sortQuads(group.memory, RenderSystem.getVertexSorting());
                        }
                        group.type.draw(mesh);
                        draws++;
                    }
                }
                list.clear();
            }
        } finally {
            pending = 0;
            drawing = false;
            if (tinted) {
                RenderSystem.setShaderColor(r, g, b, a);
            }
        }
    }

    private static boolean tinted() {
        float[] c = RenderSystem.getShaderColor();
        return c[0] != 1.0F || c[1] != 1.0F || c[2] != 1.0F || c[3] != 1.0F;
    }

    /** By the type's own description: its states are not readable otherwise, and it is asked for once per type. */
    private static int classify(RenderType type) {
        if (!type.canConsolidateConsecutiveGeometry()) {
            return ALONE;
        }
        String states = type.toString();
        if (states.startsWith("RenderType[entity_shadow:")) {
            return SHADOW;
        }
        // Maps in frames and the markers on them: every pixel is there or not, so they need no order but the layers'.
        if (states.contains(com.NiceMan9018.AetherionCore.aetherion_core.gpu.texture.MapAtlas.NAME) || states.contains("textures/atlas/map_decorations.png")) {
            return OPAQUE;
        }
        boolean opaque = states.contains("no_transparency") && states.contains("writeDepth=true") && states.contains("depth_test[<=]");
        // A name tag's background is sorted, its letters are not: all text stays in the order it was asked for.
        boolean text = states.substring(0, states.indexOf(':') + 1).contains("text"); // NeoForge's own are neoforge_text...
        return opaque ? OPAQUE : type.sortOnUpload() && !text ? BLENDED : ORDERED;
    }

    private void freeIdle() {
        var kindsLeft = kinds.values().iterator();
        while (kindsLeft.hasNext()) {
            Group[] groups = kindsLeft.next().groups;
            boolean used = false;
            for (int i = 0; i < groups.length; i++) {
                if (groups[i] != null && frame - groups[i].lastUsed > IDLE_FRAMES) {
                    groups[i].memory.close();
                    groups[i] = null;
                }
                used |= groups[i] != null;
            }
            if (!used) {
                kindsLeft.remove();
            }
        }
    }
}
