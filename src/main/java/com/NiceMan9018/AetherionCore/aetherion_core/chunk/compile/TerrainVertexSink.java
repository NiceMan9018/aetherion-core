package com.NiceMan9018.AetherionCore.aetherion_core.chunk.compile;

import com.NiceMan9018.AetherionCore.aetherion_core.shader.geometry.QuadTangent;
import com.NiceMan9018.AetherionCore.aetherion_core.chunk.FaceGroups;
import com.NiceMan9018.AetherionCore.aetherion_core.gpu.vertex.TerrainFormat;
import com.NiceMan9018.AetherionCore.aetherion_core.material.OpaqueSprite;
import com.mojang.blaze3d.vertex.VertexConsumer;
import javax.annotation.Nullable;
import it.unimi.dsi.fastutil.floats.FloatArrayList;
import net.minecraft.core.Direction;
import org.lwjgl.system.MemoryUtil;

/**
 * The {@link VertexConsumer} vanilla's block and fluid renderers write into while Aetherion meshes a
 * section. It receives exactly what vanilla's own chunk compiler would (positions relative to the
 * section, shaded and AO-darkened colors, atlas UVs, packed light) and packs each quad into the compact
 * format, bucketed by the direction the quad faces.
 *
 * <p>With the extended format (a shader pack draws the world, Phase 4b.5b) each vertex also gets
 * the quad's normal and tangent, the centre of its UVs, and its offset to the centre of the block
 * being meshed ({@link #setBlock}).
 *
 * <p>Both vanilla styles are supported: the one-call {@code addVertex(x, y, z, color, ...)} used for
 * baked models, and the chained {@code addVertex(x, y, z).setColor(...).setUv(...)} used for fluids.
 */
final class TerrainVertexSink implements VertexConsumer {
    private static final float AXIS_EPSILON = 1.0E-4F;

    final boolean sorted;
    final NativeBuffer[] groups = new NativeBuffer[FaceGroups.COUNT];
    /** Region-local quad centers, for back-to-front sorting (sorted layers only). */
    final FloatArrayList centroids = new FloatArrayList();

    private float offsetX;
    private float offsetY;
    private float offsetZ;
    private int material;
    private boolean extended;
    private int stride = TerrainFormat.STRIDE;
    /** Section-relative centre of the block being meshed; NaN when unknown (extra geometry). */
    private float blockX = Float.NaN;
    private float blockY;
    private float blockZ;
    private int emission;
    /** {@link TerrainFormat#FLAG_FLUID} while a fluid is meshed, else 0. */
    private int fluidFlag;

    // The quad being assembled.
    private final float[] qx = new float[4];
    private final float[] qy = new float[4];
    private final float[] qz = new float[4];
    private final float[] qu = new float[4];
    private final float[] qv = new float[4];
    private final int[] qColor = new int[4];
    private final int[] qLight = new int[4];
    /** Section-relative positions (before the region offset), for at_midBlock. */
    private final float[] sx = new float[4];
    private final float[] sy = new float[4];
    private final float[] sz = new float[4];
    private int vertices;
    @Nullable
    private TerrainVertexSink opaqueSink;

    // The vertex being assembled (chained style).
    private boolean pending;
    private float x;
    private float y;
    private float z;
    private float u;
    private float v;
    private int color;
    private int light;

    TerrainVertexSink(boolean sorted) {
        this.sorted = sorted;
        for (int i = 0; i < FaceGroups.COUNT; i++) {
            groups[i] = new NativeBuffer(sorted || i == 0 ? 16384 : 4096);
        }
    }

    /** Starts a section whose origin sits at {@code (x, y, z)} blocks inside its region. */
    void begin(float x, float y, float z, boolean extended) {
        this.extended = extended;
        this.stride = TerrainFormat.stride(extended);
        blockX = Float.NaN;
        emission = 0;
        fluidFlag = 0;
        offsetX = x;
        offsetY = y;
        offsetZ = z;
        vertices = 0;
        pending = false;
        centroids.clear();
        for (NativeBuffer group : groups) {
            group.reset();
        }
    }

    /** Takes the quads that follow when their texture has no see-through pixel; null keeps them here. */
    void setOpaqueSink(@Nullable TerrainVertexSink sink) {
        opaqueSink = sink;
    }

    void setMaterial(int material) {
        this.material = material;
    }

    /**
     * The block whose quads follow, at section-relative {@code (x, y, z)}, its light emission, and
     * whether the quads are its fluid.
     */
    void setBlock(int x, int y, int z, int emission, boolean fluid) {
        blockX = x + 0.5F;
        blockY = y + 0.5F;
        blockZ = z + 0.5F;
        this.emission = emission;
        this.fluidFlag = fluid ? TerrainFormat.FLAG_FLUID : 0;
    }

    /** Quads that follow belong to no block (extra geometry from other mods). */
    void clearBlock() {
        blockX = Float.NaN;
        emission = 0;
        fluidFlag = 0;
    }

    int stride() {
        return stride;
    }

    /** Completes a vertex still being chained; drops a trailing partial quad. */
    void flush() {
        if (pending) {
            commit();
        }
        vertices = 0;
    }

    long bytes() {
        long total = 0;
        for (NativeBuffer group : groups) {
            total += group.position;
        }
        return total;
    }

    // ------------------------------------------------------------------ VertexConsumer

    @Override
    public VertexConsumer addVertex(float x, float y, float z) {
        if (pending) {
            commit();
        }
        this.x = x;
        this.y = y;
        this.z = z;
        this.u = 0.0F;
        this.v = 0.0F;
        this.color = 0xFFFFFFFF;
        this.light = 0;
        pending = true;
        return this;
    }

    @Override
    public VertexConsumer setColor(int red, int green, int blue, int alpha) {
        color = (red & 0xFF) | (green & 0xFF) << 8 | (blue & 0xFF) << 16 | (alpha & 0xFF) << 24;
        return this;
    }

    @Override
    public VertexConsumer setUv(float u, float v) {
        this.u = u;
        this.v = v;
        return this;
    }

    @Override
    public VertexConsumer setUv1(int u, int v) {
        return this; // overlay: unused for terrain
    }

    @Override
    public VertexConsumer setUv2(int u, int v) {
        light = Math.min(u & 0xFFFF, 255) | Math.min(v & 0xFFFF, 255) << 8;
        return this;
    }

    @Override
    public VertexConsumer setNormal(float normalX, float normalY, float normalZ) {
        return this; // derived from the quad's winding instead
    }

    /**
     * IP.2 {@code separateAo}: vanilla's per-vertex brightness (AO times face shade) goes into the
     * colour's alpha and the RGB is left undarkened, as Iris does for terrain.
     */
    @Override
    public void putBulkData(com.mojang.blaze3d.vertex.PoseStack.Pose pose, net.minecraft.client.renderer.block.model.BakedQuad quad,
                            float[] brightness, float red, float green, float blue, float alpha, int[] lightmap,
                            int packedOverlay, boolean readAlpha) {
        if (opaqueSink != null && OpaqueSprite.isOpaque(quad.getSprite()) && OpaqueSprite.within(quad.getSprite(), quad.getVertices())) {
            opaqueSink.putBulkData(pose, quad, brightness, red, green, blue, alpha, lightmap, packedOverlay, readAlpha);
            return;
        }
        if (!com.NiceMan9018.AetherionCore.aetherion_core.shader.TerrainLighting.separateAo()) {
            VertexConsumer.super.putBulkData(pose, quad, brightness, red, green, blue, alpha, lightmap, packedOverlay, readAlpha);
            return;
        }
        aoAlpha = brightness;
        aoIndex = 0;
        try {
            VertexConsumer.super.putBulkData(pose, quad, ONES, red, green, blue, alpha, lightmap, packedOverlay, readAlpha);
        } finally {
            aoAlpha = null;
        }
    }

    private static final float[] ONES = {1.0F, 1.0F, 1.0F, 1.0F};
    /** The quad's brightness while {@link #putBulkData} writes it with {@code separateAo}, else null. */
    private float[] aoAlpha;
    private int aoIndex;

    @Override
    public void addVertex(float x, float y, float z, int argb, float u, float v, int overlay, int packedLight,
                          float normalX, float normalY, float normalZ) {
        if (aoAlpha != null && aoIndex < aoAlpha.length) {
            int ao = Math.max(0, Math.min(255, (int) (aoAlpha[aoIndex++] * 255.0F)));
            argb = argb & 0x00FFFFFF | ao << 24;
        }
        if (pending) {
            commit();
        }
        this.x = x;
        this.y = y;
        this.z = z;
        this.u = u;
        this.v = v;
        this.color = (argb >>> 16 & 0xFF) | (argb >>> 8 & 0xFF) << 8 | (argb & 0xFF) << 16 | (argb >>> 24) << 24;
        this.light = Math.min(packedLight & 0xFFFF, 255) | Math.min(packedLight >>> 16 & 0xFFFF, 255) << 8;
        commit();
    }

    // ------------------------------------------------------------------ quads

    private void commit() {
        pending = false;
        int i = vertices;
        sx[i] = x;
        sy[i] = y;
        sz[i] = z;
        qx[i] = x + offsetX;
        qy[i] = y + offsetY;
        qz[i] = z + offsetZ;
        qu[i] = u;
        qv[i] = v;
        qColor[i] = color;
        qLight[i] = light;
        if (++vertices == 4) {
            vertices = 0;
            emitQuad();
        }
    }

    private void emitQuad() {
        int group = sorted ? FaceGroups.UNASSIGNED : faceGroup();
        int face = sorted ? faceGroup() : group;
        int flags = face | fluidFlag;
        boolean ownFormat = !extended && com.NiceMan9018.AetherionCore.aetherion_core.shader.TerrainLighting.separateAo();
        if (face == FaceGroups.UNASSIGNED && ownFormat) {
            quadNormal(normal);
            flags |= TerrainFormat.encodeNormal(normal[0], normal[1], normal[2]);
        }
        boolean heights = ownFormat && !Float.isNaN(blockX);
        long start = groups[group].reserve(stride * 4L);
        long at = start;
        for (int i = 0; i < 4; i++, at += stride) {
            MemoryUtil.memPutShort(at, (short) TerrainFormat.encodePosition(qx[i]));
            MemoryUtil.memPutShort(at + 2, (short) TerrainFormat.encodePosition(qy[i]));
            MemoryUtil.memPutShort(at + 4, (short) TerrainFormat.encodePosition(qz[i]));
            MemoryUtil.memPutShort(at + 6, (short) (heights ? material | TerrainFormat.encodeHeight(sy[i] - blockY + 0.5F) : material));
            MemoryUtil.memPutInt(at + 8, qColor[i]);
            MemoryUtil.memPutShort(at + 12, (short) TerrainFormat.encodeUv(qu[i]));
            MemoryUtil.memPutShort(at + 14, (short) TerrainFormat.encodeUv(qv[i]));
            MemoryUtil.memPutShort(at + 16, (short) qLight[i]);
            MemoryUtil.memPutShort(at + 18, (short) flags);
        }
        if (extended) {
            writeExtended(start);
        }
        if (sorted) {
            centroids.add((qx[0] + qx[1] + qx[2] + qx[3]) * 0.25F);
            centroids.add((qy[0] + qy[1] + qy[2] + qy[3]) * 0.25F);
            centroids.add((qz[0] + qz[1] + qz[2] + qz[3]) * 0.25F);
        }
    }

    private final float[] tangent = new float[4];
    private final float[] normal = new float[3];

    /** Normal, tangent, UV centre and block offset of the quad just written at {@code start}. */
    private void writeExtended(long start) {
        quadNormal(normal);
        quadTangent(normal, tangent);
        int midU = TerrainFormat.encodeUv((qu[0] + qu[1] + qu[2] + qu[3]) * 0.25F);
        int midV = TerrainFormat.encodeUv((qv[0] + qv[1] + qv[2] + qv[3]) * 0.25F);
        boolean block = !Float.isNaN(blockX);
        long at = start;
        for (int i = 0; i < 4; i++, at += stride) {
            MemoryUtil.memPutByte(at + 20, snorm(normal[0]));
            MemoryUtil.memPutByte(at + 21, snorm(normal[1]));
            MemoryUtil.memPutByte(at + 22, snorm(normal[2]));
            MemoryUtil.memPutByte(at + 23, (byte) 0);
            MemoryUtil.memPutByte(at + 24, snorm(tangent[0]));
            MemoryUtil.memPutByte(at + 25, snorm(tangent[1]));
            MemoryUtil.memPutByte(at + 26, snorm(tangent[2]));
            MemoryUtil.memPutByte(at + 27, snorm(tangent[3]));
            MemoryUtil.memPutShort(at + 28, (short) midU);
            MemoryUtil.memPutShort(at + 30, (short) midV);
            MemoryUtil.memPutByte(at + 32, block ? sixtyFourths(blockX - sx[i]) : 0);
            MemoryUtil.memPutByte(at + 33, block ? sixtyFourths(blockY - sy[i]) : 0);
            MemoryUtil.memPutByte(at + 34, block ? sixtyFourths(blockZ - sz[i]) : 0);
            MemoryUtil.memPutByte(at + 35, (byte) emission);
        }
    }

    /** Unit normal of the quad from its diagonals (front faces wind counter-clockwise); +Y if degenerate. */
    private void quadNormal(float[] out) {
        float ax = qx[2] - qx[0], ay = qy[2] - qy[0], az = qz[2] - qz[0];
        float bx = qx[3] - qx[1], by = qy[3] - qy[1], bz = qz[3] - qz[1];
        float nx = ay * bz - az * by;
        float ny = az * bx - ax * bz;
        float nz = ax * by - ay * bx;
        float length = (float) Math.sqrt(nx * nx + ny * ny + nz * nz);
        if (length < 1.0E-8F) {
            out[0] = 0.0F;
            out[1] = 1.0F;
            out[2] = 0.0F;
            return;
        }
        out[0] = nx / length;
        out[1] = ny / length;
        out[2] = nz / length;
    }

    private void quadTangent(float[] n, float[] out) {
        QuadTangent.compute(n[0], n[1], n[2],
                qx[1] - qx[0], qy[1] - qy[0], qz[1] - qz[0], qu[1] - qu[0], qv[1] - qv[0],
                qx[2] - qx[0], qy[2] - qy[0], qz[2] - qz[0], qu[2] - qu[0], qv[2] - qv[0], out);
    }

    private static byte snorm(float value) {
        return (byte) Math.round(Math.max(-1.0F, Math.min(1.0F, value)) * 127.0F);
    }

    private static byte sixtyFourths(float blocks) {
        return (byte) Math.max(-127, Math.min(127, Math.round(blocks * 64.0F)));
    }

    /**
     * The group of a quad from its winding: front faces are counter-clockwise, which is also what the
     * GPU culls by, so a quad lands in the group whose back-face test matches the GPU's.
     */
    private int faceGroup() {
        float ax = qx[2] - qx[0], ay = qy[2] - qy[0], az = qz[2] - qz[0];
        float bx = qx[3] - qx[1], by = qy[3] - qy[1], bz = qz[3] - qz[1];
        float nx = ay * bz - az * by;
        float ny = az * bx - ax * bz;
        float nz = ax * by - ay * bx;
        float absX = Math.abs(nx), absY = Math.abs(ny), absZ = Math.abs(nz);
        float length = absX + absY + absZ;
        if (length < 1.0E-12F) {
            return FaceGroups.UNASSIGNED;
        }
        float tolerance = length * AXIS_EPSILON;
        if (absY <= tolerance && absZ <= tolerance && planar(qx)) {
            return FaceGroups.of(nx > 0 ? Direction.EAST : Direction.WEST);
        }
        if (absX <= tolerance && absZ <= tolerance && planar(qy)) {
            return FaceGroups.of(ny > 0 ? Direction.UP : Direction.DOWN);
        }
        if (absX <= tolerance && absY <= tolerance && planar(qz)) {
            return FaceGroups.of(nz > 0 ? Direction.SOUTH : Direction.NORTH);
        }
        return FaceGroups.UNASSIGNED;
    }

    private static boolean planar(float[] axis) {
        return Math.abs(axis[0] - axis[1]) < AXIS_EPSILON && Math.abs(axis[0] - axis[2]) < AXIS_EPSILON
                && Math.abs(axis[0] - axis[3]) < AXIS_EPSILON;
    }

    void free() {
        for (NativeBuffer group : groups) {
            group.free();
        }
    }
}
