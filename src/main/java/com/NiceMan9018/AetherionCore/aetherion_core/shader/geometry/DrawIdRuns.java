package com.NiceMan9018.AetherionCore.aetherion_core.shader.geometry;

import com.NiceMan9018.AetherionCore.aetherion_core.gpu.buffer.ImmediateUploads;
import com.NiceMan9018.AetherionCore.aetherion_core.gpu.buffer.StreamRing;
import com.NiceMan9018.AetherionCore.aetherion_core.shader.glsl.GlslPatcher;
import org.lwjgl.opengl.GL15C;
import org.lwjgl.opengl.GL20C;
import org.lwjgl.opengl.GL30C;
import org.lwjgl.system.MemoryUtil;

import java.util.Arrays;

/**
 * Where a vertex buffer's draw ids change (Phase 7.3): runs of (first vertex, entity, block entity,
 * item, colour), recorded by a {@code BufferBuilder} while a pack draws the world and carried by
 * its {@code MeshData} to the draw, where {@link #bind} expands them into one {@code ivec4} per
 * vertex at {@link GlslPatcher#DRAW_IDS_LOCATION}, or, when all vertices share their ids (a herd of one
 * mob: draws are grouped by texture), give them to the draw as the attribute's constant: the GPU reads
 * vertices over the bus, so each byte per vertex costs time. Render thread (the expansion); recording happens
 * on whichever thread fills the builder, one builder per thread.
 */
public final class DrawIdRuns {
    private static final int FIELDS = 5;

    /** Implemented by {@code BufferBuilder} and {@code MeshData} (mixins). */
    public interface Holder {
        DrawIdRuns aetherion$drawIdRuns();

        void aetherion$setDrawIdRuns(DrawIdRuns runs);

        /** Vertices written so far ({@code BufferBuilder} only). */
        default int aetherion$vertexCount() {
            return 0;
        }
    }

    /**
     * Builders created on the render thread while a pack routes the draws, until they are built:
     * the ones the next id change marks. Usually a few dozen (one per render type in use).
     */
    private static final java.util.ArrayList<Holder> OPEN = new java.util.ArrayList<>();

    private int[] data = new int[FIELDS * 4];
    private int count;

    /** A builder was created: it records runs from its first vertex on. */
    public static DrawIdRuns open(Holder builder) {
        DrawIdRuns runs = new DrawIdRuns();
        runs.mark(0);
        OPEN.add(builder);
        return runs;
    }

    /** A builder was built (or dropped): no more marks. */
    public static void closed(Holder builder) {
        for (int i = OPEN.size() - 1; i >= 0; i--) {
            if (OPEN.get(i) == builder) {
                OPEN.remove(i);
                return;
            }
        }
    }

    /** The ids changed: every open builder's next vertex starts a run with the new ones. */
    public static void markOpen() {
        for (int i = 0, n = OPEN.size(); i < n; i++) {
            Holder builder = OPEN.get(i);
            DrawIdRuns runs = builder.aetherion$drawIdRuns();
            if (runs != null) {
                runs.mark(builder.aetherion$vertexCount());
            }
        }
    }

    /** End of a frame: builders still open are not followed any further (they keep their last ids). */
    public static void endFrame() {
        OPEN.clear();
    }

    public static int openBuilders() {
        return OPEN.size();
    }

    /** From vertex {@code vertex} on, the current ids. */
    void mark(int vertex) {
        mark(vertex, DrawIds.entity(), DrawIds.blockEntity(), DrawIds.item(), DrawIds.color());
    }

    void mark(int vertex, int e, int b, int i, int c) {
        if (count > 0 && !isLast(e, b, i, c) && data[(count - 1) * FIELDS] == vertex) {
            count--; // nothing was drawn with the previous ids: replace that run
        }
        if (count > 0 && isLast(e, b, i, c)) {
            return; // the same ids again (e.g. an end and a begin with nothing drawn in between)
        }
        if ((count + 1) * FIELDS > data.length) {
            data = Arrays.copyOf(data, data.length * 2);
        }
        int at = count * FIELDS;
        data[at] = vertex;
        data[at + 1] = e;
        data[at + 2] = b;
        data[at + 3] = i;
        data[at + 4] = c;
        count++;
    }

    private boolean isLast(int e, int b, int i, int c) {
        int last = (count - 1) * FIELDS;
        return data[last + 1] == e && data[last + 2] == b && data[last + 3] == i && data[last + 4] == c;
    }

    /** Whether all of the first {@code vertexCount} vertices have the first run's ids. */
    boolean uniform(int vertexCount) {
        if (count == 0 || data[0] > 0) {
            return false;
        }
        for (int at = FIELDS, end = count * FIELDS; at < end && data[at] < vertexCount; at += FIELDS) {
            if (data[at + 1] != data[1] || data[at + 2] != data[2] || data[at + 3] != data[3] || data[at + 4] != data[4]) {
                return false;
            }
        }
        return true;
    }

    public int runs() {
        return count;
    }

    // ------------------------------------------------------------------ draw side

    private static int buffer;
    private static long scratch;
    private static int scratchVertices;
    /** For the self-test and F3: draws that took their ids from vertex runs. */
    public static int drawsWithRuns;
    /** Of these, the draws whose vertices all shared their ids, so that none were sent per vertex. */
    public static int drawsWithOneId;
    /**
     * Draws holding block entity (entity) ids drawn outside the block entity (entity) phase, so with
     * another phase's programs: must stay 0 (the phase's end flushes what vanilla left behind).
     */
    public static int drawsOutOfPhase;

    /**
     * Gives the runs over {@code vertexCount} vertices to the next draw: as the attribute's constant
     * when they are all the same, else expanded into the streaming buffer with the bound vertex array's
     * attribute pointed at it. {@link #unbind} must follow the draw.
     */
    public void bind(int vertexCount) {
        if (uniform(vertexCount)) {
            DrawIds.overrideConstant(data[1], data[2], data[3], data[4]);
            drawsWithOneId++;
        } else {
            bindPerVertex(vertexCount);
        }
        drawsWithRuns++;
        countOutOfPhase(vertexCount);
    }

    private void bindPerVertex(int vertexCount) {
        long bytes = (long) vertexCount * 16L;
        if (scratchVertices < vertexCount) {
            MemoryUtil.nmemFree(scratch);
            scratchVertices = Math.max(vertexCount, Math.max(1024, scratchVertices * 2));
            scratch = MemoryUtil.nmemAlloc((long) scratchVertices * 16L);
        }
        // Expanded in ordinary memory: the doubling copies read back what they wrote, and the
        // mapped ring is write-combined (slow to read).
        // Vertices before the first run (begun before the pack routed the draws): no ids.
        fill(scratch, 0, count > 0 ? Math.min(data[0], vertexCount) : vertexCount, DrawIds.NONE, DrawIds.NONE, DrawIds.NONE, 0);
        for (int r = 0; r < count; r++) {
            int at = r * FIELDS;
            int from = Math.min(data[at], vertexCount);
            int to = r + 1 < count ? Math.min(data[at + FIELDS], vertexCount) : vertexCount;
            fill(scratch, from, to, data[at + 1], data[at + 2], data[at + 3], data[at + 4]);
        }
        // Phase 7.4b: then one copy into the stream ring when it is in use, else glBufferData.
        StreamRing ring = ImmediateUploads.active() ? ImmediateUploads.ring() : null;
        long ringOffset = ring != null ? ring.reserve(bytes, 16L) : -1L;
        int previous = GL15C.glGetInteger(GL15C.GL_ARRAY_BUFFER_BINDING);
        if (ringOffset >= 0L) {
            MemoryUtil.memCopy(scratch, ring.address(ringOffset), bytes);
            GL15C.glBindBuffer(GL15C.GL_ARRAY_BUFFER, ring.buffer());
            GL30C.glVertexAttribIPointer(GlslPatcher.DRAW_IDS_LOCATION, 4, org.lwjgl.opengl.GL11C.GL_INT, 16, ringOffset);
        } else {
            if (buffer == 0) {
                buffer = GL15C.glGenBuffers();
            }
            GL15C.glBindBuffer(GL15C.GL_ARRAY_BUFFER, buffer);
            GL15C.nglBufferData(GL15C.GL_ARRAY_BUFFER, bytes, scratch, GL15C.GL_STREAM_DRAW);
            GL30C.glVertexAttribIPointer(GlslPatcher.DRAW_IDS_LOCATION, 4, org.lwjgl.opengl.GL11C.GL_INT, 16, 0L);
        }
        GL20C.glEnableVertexAttribArray(GlslPatcher.DRAW_IDS_LOCATION);
        GL15C.glBindBuffer(GL15C.GL_ARRAY_BUFFER, previous);
    }

    private void countOutOfPhase(int vertexCount) {
        if (!com.NiceMan9018.AetherionCore.aetherion_core.shader.pipeline.PackPipelines.inShadowPass()) {
            RenderPhase phase = RenderPhase.current();
            for (int r = 0; r < count; r++) {
                int at = r * FIELDS;
                if (data[at] < vertexCount && (data[at + 2] != DrawIds.NONE && phase != RenderPhase.BLOCK_ENTITIES
                        || data[at + 1] != DrawIds.NONE && phase != RenderPhase.ENTITIES && phase != RenderPhase.BLOCK_ENTITIES)) {
                    drawsOutOfPhase++;
                    break;
                }
            }
        }
    }

    /** Vertices [from, to) at {@code base} get these ids: one written, the rest copied in doubling blocks. */
    private static void fill(long base, int from, int to, int entity, int blockEntity, int item, int color) {
        if (to <= from) {
            return;
        }
        long start = base + (long) from * 16L;
        MemoryUtil.memPutInt(start, entity);
        MemoryUtil.memPutInt(start + 4L, blockEntity);
        MemoryUtil.memPutInt(start + 8L, item);
        MemoryUtil.memPutInt(start + 12L, color);
        long filled = 16L;
        long total = (long) (to - from) * 16L;
        while (filled < total) {
            long chunk = Math.min(filled, total - filled);
            MemoryUtil.memCopy(start, start + filled, chunk);
            filled += chunk;
        }
    }

    /** After the draw: vanilla's programs must never see this attribute enabled on the shared vertex array. */
    public static void unbind() {
        DrawIds.endOverride();
        GL20C.glDisableVertexAttribArray(GlslPatcher.DRAW_IDS_LOCATION);
    }
}
