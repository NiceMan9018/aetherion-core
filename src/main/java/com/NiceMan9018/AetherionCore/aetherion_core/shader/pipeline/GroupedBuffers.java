package com.NiceMan9018.AetherionCore.aetherion_core.shader.pipeline;

import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;

/**
 * Phase 9.1: the "fixed buffers" of a {@link MultiBufferSource.BufferSource} that has one for every
 * render type it is asked for. Vanilla's immediate source has a single shared buffer, so each change of
 * render type (each entity texture, each item, each glyph page) ends the previous batch: under a shader
 * pack each of those is a pack program setup and a draw. With a buffer per type, every type is drawn
 * once, at {@code endBatch()}, in the order the types were first asked for. The source's {@code getBuffer}
 * looks a type up with {@code get}, so creating it there is all it takes.
 *
 * <p>Only for passes where the order between different render types does not matter for the
 * result (the shadow pass: depth, and shadow colour written by the pack's own blend rules). Render
 * thread.
 */
public final class GroupedBuffers extends LinkedHashMap<RenderType, ByteBufferBuilder> {
    /** Bound on distinct types (texture-specific types are cached by vanilla, so the set is finite). */
    private static final int MAX_TYPES = 512;
    private static final int INITIAL_BYTES = 16 * 1024;
    /** A type's buffer is freed after this many {@link #endFrame} calls without use. */
    private static final int IDLE_FRAMES = 600;

    private final Map<RenderType, Integer> lastUsed = new LinkedHashMap<>();
    private int frame;

    /** {@code getBuffer} asks for every type here: a type without a buffer gets one (null past the bound: shared). */
    @Override
    public ByteBufferBuilder get(Object key) {
        ByteBufferBuilder buffer = super.get(key);
        if (buffer == null && key instanceof RenderType type && size() < MAX_TYPES) {
            buffer = new ByteBufferBuilder(INITIAL_BYTES);
            put(type, buffer);
            if (!isGlint(type)) {
                moveGlintsLast();
            }
        }
        if (buffer != null) {
            lastUsed.put((RenderType) key, frame);
        }
        return buffer;
    }

    /**
     * Enchantment glint draws with an equal depth test over the item it covers, so it has to be drawn after
     * it. Vanilla asks for the glint first ({@code getFoilBuffer}), and {@code endBatch()} draws in the map's
     * order, so glint types are kept at the end of it (as in vanilla's fixed buffers).
     */
    private void moveGlintsLast() {
        java.util.List<Map.Entry<RenderType, ByteBufferBuilder>> glints = null;
        for (Map.Entry<RenderType, ByteBufferBuilder> entry : entrySet()) {
            if (isGlint(entry.getKey())) {
                if (glints == null) {
                    glints = new java.util.ArrayList<>();
                }
                glints.add(Map.entry(entry.getKey(), entry.getValue()));
            }
        }
        if (glints != null) {
            for (Map.Entry<RenderType, ByteBufferBuilder> glint : glints) {
                super.remove(glint.getKey());
                super.put(glint.getKey(), glint.getValue());
            }
        }
    }

    static boolean isGlint(RenderType type) {
        return type.toString().contains("glint");
    }

    /** After the source's {@code endBatch()}: frees the buffers of types not drawn for a while. */
    public void endFrame() {
        frame++;
        Iterator<Map.Entry<RenderType, ByteBufferBuilder>> it = entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<RenderType, ByteBufferBuilder> entry = it.next();
            Integer used = lastUsed.get(entry.getKey());
            if (used == null || frame - used > IDLE_FRAMES) {
                entry.getValue().close();
                lastUsed.remove(entry.getKey());
                it.remove();
            }
        }
    }

    public void closeAll() {
        for (ByteBufferBuilder buffer : values()) {
            buffer.close();
        }
        clear();
        lastUsed.clear();
    }
}
