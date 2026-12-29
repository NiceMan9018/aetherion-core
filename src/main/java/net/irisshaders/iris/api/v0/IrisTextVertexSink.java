package net.irisshaders.iris.api.v0;

import com.mojang.blaze3d.vertex.VertexFormat;

import java.nio.ByteBuffer;

/** Aetherion Core's implementation of the public Iris text sink (see {@link IrisApi}). */
public interface IrisTextVertexSink {
    VertexFormat getUnderlyingVertexFormat();

    ByteBuffer getUnderlyingByteBuffer();

    /** Writes one glyph quad: corners (x1, y1) and (x2, y2) at depth z, ARGB color, uv corners, packed light. */
    void quad(float x1, float y1, float x2, float y2, float z, int color, float u1, float v1, float u2, float v2, int light);
}
