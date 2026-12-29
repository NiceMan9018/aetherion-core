package com.NiceMan9018.AetherionCore.aetherion_core.shader.pipeline;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexBuffer;
import com.mojang.blaze3d.vertex.VertexFormat;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.ShaderInstance;
import org.joml.Matrix4f;

/**
 * Under a shader pack Iris draws a closed shape in the fog colour around the camera before vanilla's
 * sky, so the pack's sky programs also cover the horizon and below, where vanilla only clears the
 * screen (play-test bug B2). Here: an eight-sided prism at the render distance, from y -16 to 16.
 */
public final class Horizon {
    private static final int SIDES = 8;
    private static final float HEIGHT = 16.0F;
    private static VertexBuffer buffer;
    private static int radius;
    /** Draws by a pack program since start, for the self-test. */
    public static int packDraws;

    private Horizon() {
    }

    /** Draws it with the {@code position} shader, without depth writes. Render thread only. */
    public static void draw(Matrix4f modelView, Matrix4f projection, int renderDistanceChunks) {
        int wanted = Math.min(renderDistanceChunks * 16, 256);
        if (buffer == null || wanted != radius) {
            build(wanted);
        }
        float[] fog = RenderSystem.getShaderFogColor();
        RenderSystem.depthMask(false);
        RenderSystem.disableCull();
        RenderSystem.setShaderColor(fog[0], fog[1], fog[2], 1.0F);
        // Through RenderSystem.getShader: that is where the pack's program replaces vanilla's.
        RenderSystem.setShader(GameRenderer::getPositionShader);
        ShaderInstance shader = RenderSystem.getShader();
        buffer.bind();
        buffer.drawWithShader(modelView, projection, shader);
        VertexBuffer.unbind();
        RenderSystem.setShaderColor(1.0F, 1.0F, 1.0F, 1.0F);
        RenderSystem.enableCull();
        RenderSystem.depthMask(true);
        if (shader instanceof PackShaderInstance) {
            packDraws++;
        }
    }

    private static void build(int newRadius) {
        if (buffer != null) {
            buffer.close();
        }
        radius = newRadius;
        BufferBuilder builder = Tesselator.getInstance().begin(VertexFormat.Mode.TRIANGLES, DefaultVertexFormat.POSITION);
        for (int i = 0; i < SIDES; i++) {
            double a = 2.0 * Math.PI * (i + 0.5) / SIDES;
            double b = 2.0 * Math.PI * (i + 1.5) / SIDES;
            float x0 = (float) (Math.cos(a) * radius);
            float z0 = (float) (Math.sin(a) * radius);
            float x1 = (float) (Math.cos(b) * radius);
            float z1 = (float) (Math.sin(b) * radius);
            // Wall.
            builder.addVertex(x0, -HEIGHT, z0);
            builder.addVertex(x1, -HEIGHT, z1);
            builder.addVertex(x1, HEIGHT, z1);
            builder.addVertex(x0, -HEIGHT, z0);
            builder.addVertex(x1, HEIGHT, z1);
            builder.addVertex(x0, HEIGHT, z0);
            // Top and bottom.
            builder.addVertex(0.0F, HEIGHT, 0.0F);
            builder.addVertex(x0, HEIGHT, z0);
            builder.addVertex(x1, HEIGHT, z1);
            builder.addVertex(0.0F, -HEIGHT, 0.0F);
            builder.addVertex(x1, -HEIGHT, z1);
            builder.addVertex(x0, -HEIGHT, z0);
        }
        buffer = new VertexBuffer(VertexBuffer.Usage.STATIC);
        buffer.bind();
        buffer.upload(builder.buildOrThrow());
        VertexBuffer.unbind();
    }
}
