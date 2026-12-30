package com.NiceMan9018.AetherionCore.aetherion_core.gpu.vertex;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import org.joml.Matrix4f;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * The letters of one side of a sign, recorded once from vanilla's own text drawing and written again every frame.
 * Vanilla looks up, measures and builds every letter each frame although the text does not change. Colour, outline,
 * underline and the like are in the recording; the light is not, it is given when drawing. Render thread.
 */
public final class SignTextMesh {
    /** Implemented by {@code SignText} (mixin): keeps the recording for as long as the text exists. */
    public interface Holder {
        SignTextMesh aetherion$mesh();

        void aetherion$setMesh(SignTextMesh mesh);
    }

    /** What a recording was made for; another key means recording again. */
    public record Key(Object renderer, boolean front, boolean outline, boolean filtered, int lineHeight, int maxWidth, int fonts) {
    }

    /** Ints per corner: x, y, z, colour (r, g, b, a bytes), u, v. */
    private static final int STRIDE = 6;
    /** A side is left out when the eye is this far (blocks) behind it: view bobbing moves the eye about 0.1. */
    private static final float BEHIND = 0.2F;

    /** Counts up whenever letters may have moved in their texture (resource packs, font options). */
    private static int fonts;
    /** For tests. */
    public static long recorded, replayed, sidesLeftOut;

    private final Key key;
    /** False for text that changes by itself (obfuscated): vanilla draws it. */
    private final boolean still;
    private final RenderType[] types;
    /** The first int after each type's corners. */
    private final int[] ends;
    private final int[] data;

    private SignTextMesh(Key key, boolean still, Recorder recorder) {
        this.key = key;
        this.still = still;
        this.types = still ? recorder.types.toArray(new RenderType[0]) : new RenderType[0];
        this.ends = new int[types.length];
        for (int i = 0; i < ends.length; i++) {
            ends[i] = i + 1 < ends.length ? recorder.starts.get(i + 1) : recorder.size;
        }
        this.data = still ? Arrays.copyOf(recorder.data, recorder.size) : new int[0];
        recorded++;
    }

    public static int fonts() {
        return fonts;
    }

    public static void fontsChanged() {
        fonts++;
    }

    public static SignTextMesh of(Key key, boolean still, Recorder recorder) {
        return new SignTextMesh(key, still, recorder);
    }

    public boolean fits(Key other) {
        return key.equals(other);
    }

    public boolean still() {
        return still;
    }

    /** Whether the eye (the origin) is behind the plane through {@code (x, y, z)} that faces {@code towards} along z. */
    public static boolean facesAway(Matrix4f pose, float x, float y, float z, float towards) {
        float nx = pose.m20() * towards, ny = pose.m21() * towards, nz = pose.m22() * towards;
        float px = pose.m00() * x + pose.m10() * y + pose.m20() * z * towards + pose.m30();
        float py = pose.m01() * x + pose.m11() * y + pose.m21() * z * towards + pose.m31();
        float pz = pose.m02() * x + pose.m12() * y + pose.m22() * z * towards + pose.m32();
        return nx * px + ny * py + nz * pz > BEHIND * (float) Math.sqrt(nx * nx + ny * ny + nz * nz);
    }

    public void draw(PoseStack.Pose pose, MultiBufferSource buffers, int light) {
        Matrix4f m = pose.pose();
        int at = 0;
        for (int t = 0; t < types.length; t++) {
            VertexConsumer buffer = buffers.getBuffer(types[t]);
            for (int end = ends[t]; at < end; at += STRIDE) {
                float x = Float.intBitsToFloat(data[at]);
                float y = Float.intBitsToFloat(data[at + 1]);
                float z = Float.intBitsToFloat(data[at + 2]);
                int c = data[at + 3];
                buffer.addVertex(m.m00() * x + m.m10() * y + m.m20() * z + m.m30(),
                                m.m01() * x + m.m11() * y + m.m21() * z + m.m31(),
                                m.m02() * x + m.m12() * y + m.m22() * z + m.m32())
                        .setColor(c & 255, c >> 8 & 255, c >> 16 & 255, c >>> 24)
                        .setUv(Float.intBitsToFloat(data[at + 4]), Float.intBitsToFloat(data[at + 5]))
                        .setLight(light);
            }
        }
        replayed++;
    }

    /** Stands in for the game's buffers while vanilla draws the text once. */
    public static final class Recorder implements MultiBufferSource, VertexConsumer {
        private final List<RenderType> types = new ArrayList<>();
        private final List<Integer> starts = new ArrayList<>();
        private int[] data = new int[64 * STRIDE];
        private int size;

        @Override
        public VertexConsumer getBuffer(RenderType type) {
            if (types.isEmpty() || types.get(types.size() - 1) != type) {
                types.add(type);
                starts.add(size);
            }
            return this;
        }

        @Override
        public VertexConsumer addVertex(float x, float y, float z) {
            if (size + STRIDE > data.length) {
                data = Arrays.copyOf(data, data.length * 2);
            }
            data[size] = Float.floatToRawIntBits(x);
            data[size + 1] = Float.floatToRawIntBits(y);
            data[size + 2] = Float.floatToRawIntBits(z);
            size += STRIDE;
            return this;
        }

        @Override
        public VertexConsumer setColor(int red, int green, int blue, int alpha) {
            data[size - STRIDE + 3] = red & 255 | (green & 255) << 8 | (blue & 255) << 16 | (alpha & 255) << 24;
            return this;
        }

        @Override
        public VertexConsumer setUv(float u, float v) {
            data[size - STRIDE + 4] = Float.floatToRawIntBits(u);
            data[size - STRIDE + 5] = Float.floatToRawIntBits(v);
            return this;
        }

        @Override
        public VertexConsumer setUv1(int u, int v) {
            return this;
        }

        @Override
        public VertexConsumer setUv2(int u, int v) {
            return this;
        }

        @Override
        public VertexConsumer setNormal(float x, float y, float z) {
            return this;
        }
    }
}
