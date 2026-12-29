package com.NiceMan9018.AetherionCore.aetherion_core.shader.geometry;

import com.NiceMan9018.AetherionCore.aetherion_core.gpu.buffer.ImmediateUploads;
import com.NiceMan9018.AetherionCore.aetherion_core.gpu.buffer.StreamRing;
import com.NiceMan9018.AetherionCore.aetherion_core.shader.glsl.GlslPatcher;
import com.mojang.blaze3d.vertex.MeshData;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.mojang.blaze3d.vertex.VertexFormatElement;
import org.lwjgl.opengl.GL11C;
import org.lwjgl.opengl.GL15C;
import org.lwjgl.opengl.GL20C;
import org.lwjgl.system.MemoryUtil;

/**
 * {@code mc_midTexCoord} and {@code at_tangent} for vanilla's quads drawn with a pack program
 * (entities, the hand, block entities, text, particles), the same for a quad's four vertices. The first
 * is the centre of its texture coordinates: packs use it to find a vertex's place in its texture
 * (generated normals, POM, the iPBR materials of entities and items). The tangent orients normal maps.
 * Read from the mesh just before vanilla's upload closes it
 * ({@link #capture}) and given to the draw as a vertex attribute ({@link #bind}). Render thread.
 */
public final class MidTexCoords {
    private static final int BYTES = 12; // per vertex: vec2 centre, tangent as 4 signed normalized bytes
    private static final int TANGENT = 8;

    private static final float[] TANGENT_SCRATCH = new float[4];
    private static long scratch;
    private static int scratchVertices;
    /** Vertices captured for the next draw, -1 when there is none. */
    private static int pending = -1;
    private static int buffer;
    /** For the self-test: draws that got per-vertex centres. */
    public static int drawsWithMidTexCoords;

    private MidTexCoords() {
    }

    /** Before upload: the quad centres of a quad mesh with texture coordinates (no-op otherwise). */
    public static void capture(MeshData mesh) {
        pending = -1;
        MeshData.DrawState state = mesh.drawState();
        VertexFormat format = state.format();
        int vertices = state.vertexCount();
        if (state.mode() != VertexFormat.Mode.QUADS || vertices == 0 || (vertices & 3) != 0
                || !format.contains(VertexFormatElement.UV0) || !format.contains(VertexFormatElement.POSITION)) {
            return;
        }
        if (scratchVertices < vertices) {
            MemoryUtil.nmemFree(scratch);
            scratchVertices = Math.max(vertices, Math.max(1024, scratchVertices * 2));
            scratch = MemoryUtil.nmemAlloc((long) scratchVertices * BYTES);
        }
        compute(MemoryUtil.memAddress(mesh.vertexBuffer()), format.getVertexSize(),
                format.getOffset(VertexFormatElement.POSITION), format.getOffset(VertexFormatElement.UV0),
                format.contains(VertexFormatElement.NORMAL) ? format.getOffset(VertexFormatElement.NORMAL) : -1, vertices, scratch);
        pending = vertices;
    }

    /**
     * Writes each quad's centre uv and tangent for its 4 vertices: {@code vertices} vertices of
     * {@code stride} bytes with the elements at the given offsets ({@code normalOffset} -1: none, the
     * quad's own plane is used).
     */
    static void compute(long source, int stride, int positionOffset, int uvOffset, int normalOffset, int vertices, long target) {
        float[] tangent = TANGENT_SCRATCH;
        for (int quad = 0; quad < vertices; quad += 4) {
            float u = 0.0F;
            float v = 0.0F;
            for (int k = 0; k < 4; k++) {
                long at = source + (long) (quad + k) * stride + uvOffset;
                u += MemoryUtil.memGetFloat(at);
                v += MemoryUtil.memGetFloat(at + 4L);
            }
            u *= 0.25F;
            v *= 0.25F;
            long first = source + (long) quad * stride;
            int packed = packedTangent(first + positionOffset, first + uvOffset, normalOffset < 0 ? 0L : first + normalOffset, stride, tangent);
            for (int k = 0; k < 4; k++) {
                long to = target + (long) (quad + k) * BYTES;
                MemoryUtil.memPutFloat(to, u);
                MemoryUtil.memPutFloat(to + 4L, v);
                MemoryUtil.memPutInt(to + TANGENT, packed);
            }
        }
    }

    /** @param normal address of the first vertex's normal, 0 without one */
    private static int packedTangent(long position, long uv, long normal, int stride, float[] out) {
        float x = MemoryUtil.memGetFloat(position);
        float y = MemoryUtil.memGetFloat(position + 4L);
        float z = MemoryUtil.memGetFloat(position + 8L);
        float u = MemoryUtil.memGetFloat(uv);
        float v = MemoryUtil.memGetFloat(uv + 4L);
        long p1 = position + stride;
        long p2 = p1 + stride;
        long t1 = uv + stride;
        long t2 = t1 + stride;
        float e1x = MemoryUtil.memGetFloat(p1) - x;
        float e1y = MemoryUtil.memGetFloat(p1 + 4L) - y;
        float e1z = MemoryUtil.memGetFloat(p1 + 8L) - z;
        float e2x = MemoryUtil.memGetFloat(p2) - x;
        float e2y = MemoryUtil.memGetFloat(p2 + 4L) - y;
        float e2z = MemoryUtil.memGetFloat(p2 + 8L) - z;
        float nx;
        float ny;
        float nz;
        if (normal != 0L) {
            nx = MemoryUtil.memGetByte(normal);
            ny = MemoryUtil.memGetByte(normal + 1L);
            nz = MemoryUtil.memGetByte(normal + 2L);
        } else {
            nx = e1y * e2z - e1z * e2y;
            ny = e1z * e2x - e1x * e2z;
            nz = e1x * e2y - e1y * e2x;
        }
        float length = (float) Math.sqrt(nx * nx + ny * ny + nz * nz);
        if (length > 0.0F) {
            nx /= length;
            ny /= length;
            nz /= length;
        } else {
            ny = 1.0F;
        }
        QuadTangent.compute(nx, ny, nz, e1x, e1y, e1z, MemoryUtil.memGetFloat(t1) - u, MemoryUtil.memGetFloat(t1 + 4L) - v,
                e2x, e2y, e2z, MemoryUtil.memGetFloat(t2) - u, MemoryUtil.memGetFloat(t2 + 4L) - v, out);
        return snorm(out[0]) | snorm(out[1]) << 8 | snorm(out[2]) << 16 | snorm(out[3]) << 24;
    }

    private static int snorm(float value) {
        return Math.round(value * 127.0F) & 0xFF;
    }

    /**
     * Points {@code mc_midTexCoord} and {@code at_tangent} at the captured values for the next draw; false (and the
     * constants from {@code PackShaderInstance.apply} stay) when nothing was captured.
     * {@link #unbind} must follow the draw.
     */
    public static boolean bind() {
        int vertices = pending;
        pending = -1;
        if (vertices < 0) {
            return false;
        }
        long bytes = (long) vertices * BYTES;
        int location = GlslPatcher.EXTRA_ATTRIBUTE_LOCATIONS.get("mc_midTexCoord");
        int tangent = GlslPatcher.EXTRA_ATTRIBUTE_LOCATIONS.get("at_tangent");
        StreamRing ring = ImmediateUploads.active() ? ImmediateUploads.ring() : null;
        long ringOffset = ring != null ? ring.reserve(bytes, 16L) : -1L;
        int previous = GL15C.glGetInteger(GL15C.GL_ARRAY_BUFFER_BINDING);
        if (ringOffset >= 0L) {
            MemoryUtil.memCopy(scratch, ring.address(ringOffset), bytes);
            GL15C.glBindBuffer(GL15C.GL_ARRAY_BUFFER, ring.buffer());
            GL20C.glVertexAttribPointer(location, 2, GL11C.GL_FLOAT, false, BYTES, ringOffset);
            GL20C.glVertexAttribPointer(tangent, 4, GL11C.GL_BYTE, true, BYTES, ringOffset + TANGENT);
        } else {
            if (buffer == 0) {
                buffer = GL15C.glGenBuffers();
            }
            GL15C.glBindBuffer(GL15C.GL_ARRAY_BUFFER, buffer);
            GL15C.nglBufferData(GL15C.GL_ARRAY_BUFFER, bytes, scratch, GL15C.GL_STREAM_DRAW);
            GL20C.glVertexAttribPointer(location, 2, GL11C.GL_FLOAT, false, BYTES, 0L);
            GL20C.glVertexAttribPointer(tangent, 4, GL11C.GL_BYTE, true, BYTES, TANGENT);
        }
        GL20C.glEnableVertexAttribArray(location);
        GL20C.glEnableVertexAttribArray(tangent);
        GL15C.glBindBuffer(GL15C.GL_ARRAY_BUFFER, previous);
        drawsWithMidTexCoords++;
        return true;
    }

    /** After the draw: vanilla's programs must never see these attributes enabled on the shared vertex array. */
    public static void unbind() {
        GL20C.glDisableVertexAttribArray(GlslPatcher.EXTRA_ATTRIBUTE_LOCATIONS.get("mc_midTexCoord"));
        GL20C.glDisableVertexAttribArray(GlslPatcher.EXTRA_ATTRIBUTE_LOCATIONS.get("at_tangent"));
    }
}
