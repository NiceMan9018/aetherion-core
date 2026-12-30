package com.NiceMan9018.AetherionCore.aetherion_core.portal;

import com.NiceMan9018.AetherionCore.aetherion_core.api.viewport.PortalShape;
import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import java.nio.FloatBuffer;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.lwjgl.opengl.GL11C;
import org.lwjgl.opengl.GL20C;
import org.lwjgl.opengl.GL30C;
import org.lwjgl.system.MemoryStack;

/**
 * The shining edge between a portal's surface and the world behind it, while that opens from the middle. Added to the finished
 * picture, so it is there with every shader pack in the OptiFine format and without one; packs in Aetherion's own format
 * draw it themselves. Render thread only.
 */
final class PortalRim {
    private record Rim(Vec3 center, Vec3 right, Vec3 up, Matrix4f transform, float open, int color) {
    }

    private static final String VERTEX = """
            #version 330 core
            uniform mat4 u_Transform;
            uniform vec3 u_Center;
            uniform vec3 u_Right;
            uniform vec3 u_Up;
            out vec2 v_At;
            void main() {
                v_At = vec2(gl_VertexID & 1, gl_VertexID >> 1) * 2.0 - 1.0;
                gl_Position = u_Transform * vec4(u_Center + u_Right * v_At.x + u_Up * v_At.y, 1.0);
            }
            """;
    private static final String FRAGMENT = """
            #version 330 core
            uniform vec3 u_Color;
            uniform vec3 u_Edge; // xy: half the opening's size in blocks, z: where the edge is, in those
            in vec2 v_At;
            layout(location = 0) out vec4 color;
            void main() {
                float off = abs(length(v_At) - u_Edge.z) * min(u_Edge.x, u_Edge.y);
                color = vec4(u_Color * 0.9 * exp(-off * 7.0) + vec3(0.55) * exp(-off * 32.0), 1.0);
            }
            """;

    private static final List<Rim> rims = new ArrayList<>();
    private static int program;
    private static int vertexArray;
    private static int transform;
    private static int center;
    private static int right;
    private static int up;
    private static int color;
    private static int edge;

    private PortalRim() {
    }

    static void beginFrame() {
        rims.clear();
    }

    static void add(PortalShape.Rect rect, Vec3 eye, Matrix4f transform, float open, int color) {
        rims.add(new Rim(rect.center().subtract(eye), rect.right().scale(rect.width() * 0.5), rect.up().scale(rect.height() * 0.5),
                new Matrix4f(transform), open, color));
    }

    /** @return whether anything was drawn; the caller resets the state */
    static boolean draw(RenderTarget main) {
        if (rims.isEmpty()) {
            return false;
        }
        if (program == 0) {
            create();
        }
        main.bindWrite(true);
        GL11C.glDisable(GL11C.GL_STENCIL_TEST);
        RenderSystem.colorMask(true, true, true, false);
        RenderSystem.depthMask(false);
        RenderSystem.enableDepthTest();
        RenderSystem.depthFunc(GL11C.GL_LEQUAL);
        RenderSystem.enablePolygonOffset();
        RenderSystem.polygonOffset(-1.0F, -2.0F);
        RenderSystem.disableCull();
        RenderSystem.enableBlend();
        RenderSystem.blendFunc(GlStateManager.SourceFactor.ONE, GlStateManager.DestFactor.ONE);
        GlStateManager._glUseProgram(program);
        GL30C.glBindVertexArray(vertexArray);
        for (Rim rim : rims) {
            try (MemoryStack stack = MemoryStack.stackPush()) {
                FloatBuffer matrix = stack.mallocFloat(16);
                GL20C.glUniformMatrix4fv(transform, false, rim.transform.get(matrix));
            }
            set(center, rim.center);
            set(right, rim.right);
            set(up, rim.up);
            // There at once, and gone when the edge reaches the frame.
            float bright = Math.min(rim.open * 12.0F, 1.0F) * Mth.clamp((1.0F - rim.open) * 3.0F, 0.0F, 1.0F);
            GL20C.glUniform3f(color, (rim.color >> 16 & 255) / 255.0F * bright, (rim.color >> 8 & 255) / 255.0F * bright, (rim.color & 255) / 255.0F * bright);
            GL20C.glUniform3f(edge, (float) rim.right.length(), (float) rim.up.length(), PortalOpening.edge(rim.open));
            GL11C.glDrawArrays(GL11C.GL_TRIANGLE_STRIP, 0, 4);
        }
        GlStateManager._glUseProgram(0);
        RenderSystem.defaultBlendFunc();
        RenderSystem.disableBlend();
        RenderSystem.polygonOffset(0.0F, 0.0F);
        RenderSystem.disablePolygonOffset();
        rims.clear();
        return true;
    }

    private static void set(int uniform, Vec3 v) {
        GL20C.glUniform3f(uniform, (float) v.x, (float) v.y, (float) v.z);
    }

    private static void create() {
        int id = GL20C.glCreateProgram();
        int[] types = {GL20C.GL_VERTEX_SHADER, GL20C.GL_FRAGMENT_SHADER};
        String[] texts = {VERTEX, FRAGMENT};
        String log = "";
        for (int i = 0; i < 2; i++) {
            int shader = GL20C.glCreateShader(types[i]);
            GL20C.glShaderSource(shader, texts[i]);
            GL20C.glCompileShader(shader);
            log += GL20C.glGetShaderInfoLog(shader);
            GL20C.glAttachShader(id, shader);
            GL20C.glDeleteShader(shader); // once the program is
        }
        GL20C.glLinkProgram(id);
        if (GL20C.glGetProgrami(id, GL20C.GL_LINK_STATUS) == 0) {
            throw new IllegalStateException("Portal rim shader failed: " + log + GL20C.glGetProgramInfoLog(id));
        }
        program = id;
        transform = GL20C.glGetUniformLocation(id, "u_Transform");
        center = GL20C.glGetUniformLocation(id, "u_Center");
        right = GL20C.glGetUniformLocation(id, "u_Right");
        up = GL20C.glGetUniformLocation(id, "u_Up");
        color = GL20C.glGetUniformLocation(id, "u_Color");
        edge = GL20C.glGetUniformLocation(id, "u_Edge");
        vertexArray = GL30C.glGenVertexArrays();
    }

    static void release() {
        rims.clear();
        if (program != 0) {
            GL20C.glDeleteProgram(program);
            GL30C.glDeleteVertexArrays(vertexArray);
            program = 0;
        }
    }
}
