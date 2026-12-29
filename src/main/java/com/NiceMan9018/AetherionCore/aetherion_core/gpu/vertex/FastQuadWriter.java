package com.NiceMan9018.AetherionCore.aetherion_core.gpu.vertex;

import com.NiceMan9018.AetherionCore.aetherion_core.AetherionConfig;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import java.nio.ByteOrder;
import javax.annotation.Nullable;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.core.Vec3i;
import net.minecraft.util.FastColor;
import org.joml.Matrix3f;
import org.joml.Matrix4f;
import org.joml.Vector3f;

/**
 * Phase 7.4b: {@code VertexConsumer.putBulkData} for a plain {@link BufferBuilder}, without its per-vertex
 * work (an {@code IntBuffer} copy of the vertex into a stack buffer, byte reads through it, two new
 * vectors, NeoForge's baked-light and baked-normal helpers reading the buffer again). Reads the quad's
 * ints directly and hands each vertex to the builder's own {@code addVertex}, which writes
 * {@code NEW_ENTITY} and {@code BLOCK} vertices with direct stores. The result is the same bytes,
 * including vanilla's quirk that a baked normal stays in effect for the quad's later vertices
 * ({@code applyBakedNormals} overwrites the shared face normal). Any thread (no shared state).
 */
public final class FastQuadWriter {
    private static final boolean LITTLE_ENDIAN = ByteOrder.nativeOrder() == ByteOrder.LITTLE_ENDIAN;
    /** Ints per vertex in a baked quad ({@code IQuadTransformer.STRIDE}). */
    private static final int STRIDE = 8;

    private FastQuadWriter() {
    }

    /** Whether {@link #put} would take this consumer (an exact {@code BufferBuilder}, option on). */
    public static boolean accepts(VertexConsumer consumer) {
        return AetherionConfig.fastQuadWriting && LITTLE_ENDIAN && consumer.getClass() == BufferBuilder.class;
    }

    /**
     * Vanilla's 10-argument {@code putBulkData}; {@code brightness} null means 1 for every vertex,
     * {@code lightmap} null means {@code packedLight} for every vertex. Returns false (and writes
     * nothing) when the caller must use the consumer's own method.
     */
    public static boolean put(VertexConsumer consumer, PoseStack.Pose pose, BakedQuad quad, @Nullable float[] brightness,
                              float red, float green, float blue, float alpha,
                              @Nullable int[] lightmap, int packedLight, int packedOverlay, boolean readAlpha) {
        if (!accepts(consumer)) {
            return false;
        }
        int[] vertices = quad.getVertices();
        int count = vertices.length / STRIDE;
        if (brightness != null && brightness.length < count || lightmap != null && lightmap.length < count) {
            return false;
        }
        BufferBuilder builder = (BufferBuilder) consumer;
        Vec3i face = quad.getDirection().getNormal();
        Matrix4f matrix = pose.pose();
        Matrix3f normalMatrix = pose.normal();
        Vector3f normal = pose.transformNormal((float) face.getX(), (float) face.getY(), (float) face.getZ(), new Vector3f());
        Vector3f position = new Vector3f();
        int flatAlpha = (int) (alpha * 255.0F);
        for (int l = 0; l < count; l++) {
            int at = l * STRIDE;
            float x = Float.intBitsToFloat(vertices[at]);
            float y = Float.intBitsToFloat(vertices[at + 1]);
            float z = Float.intBitsToFloat(vertices[at + 2]);
            int baked = vertices[at + 3]; // bytes 12..15: r, g, b, a
            float b = brightness == null ? 1.0F : brightness[l];
            float r;
            float g;
            float bl;
            if (readAlpha) {
                r = (float) (baked & 255) * b * red;
                g = (float) (baked >> 8 & 255) * b * green;
                bl = (float) (baked >> 16 & 255) * b * blue;
            } else {
                r = b * red * 255.0F;
                g = b * green * 255.0F;
                bl = b * blue * 255.0F;
            }
            int vertexAlpha = readAlpha ? (int) ((alpha * (float) (baked >>> 24) / 255.0F) * 255) : flatAlpha;
            int color = FastColor.ARGB32.color(vertexAlpha, (int) r, (int) g, (int) bl);
            int light = lightmap == null ? packedLight : lightmap[l];
            int bakedLight = vertices[at + 6]; // bytes 24..27: block light, sky light (u16 each)
            int block = Math.max(light & 0xFFFF, bakedLight & 0xFFFF);
            int sky = Math.max(light >> 16 & 0xFFFF, bakedLight >>> 16);
            float u = Float.intBitsToFloat(vertices[at + 4]);
            float v = Float.intBitsToFloat(vertices[at + 5]);
            matrix.transformPosition(x, y, z, position);
            int bakedNormal = vertices[at + 7]; // bytes 28..30: x, y, z (signed)
            byte nx = (byte) bakedNormal;
            byte ny = (byte) (bakedNormal >> 8);
            byte nz = (byte) (bakedNormal >> 16);
            if (nx != 0 || ny != 0 || nz != 0) {
                normal.set(nx / 127f, ny / 127f, nz / 127f);
                normal.mul(normalMatrix);
            }
            builder.addVertex(position.x(), position.y(), position.z(), color, u, v, packedOverlay, block | sky << 16,
                    normal.x(), normal.y(), normal.z());
        }
        return true;
    }
}
