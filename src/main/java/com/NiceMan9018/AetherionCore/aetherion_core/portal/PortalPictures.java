package com.NiceMan9018.AetherionCore.aetherion_core.portal;

import com.NiceMan9018.AetherionCore.aetherion_core.AetherionConfig;
import com.NiceMan9018.AetherionCore.aetherion_core.chunk.FogParams;
import com.NiceMan9018.AetherionCore.aetherion_core.shader.pipeline.PackPipelines;
import com.NiceMan9018.AetherionCore.aetherion_core.world.RenderWorldContext;
import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import java.nio.FloatBuffer;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BooleanSupplier;
import javax.annotation.Nullable;
import net.minecraft.client.Minecraft;
import org.joml.Matrix4f;
import org.lwjgl.opengl.GL11C;
import org.lwjgl.opengl.GL13C;
import org.lwjgl.opengl.GL15C;
import org.lwjgl.opengl.GL20C;
import org.lwjgl.opengl.GL30C;
import org.lwjgl.system.MemoryStack;

/**
 * Under a shader pack, what is behind a portal into another dimension as a finished picture: drawn before the
 * player's world with that dimension's own pipeline, at screen size (times the Portal Render Scale), and put into the
 * portal after the pack's last pass, so none of the player's world's fog, light or tone mapping touches it.
 * Vanilla's fog between the eye and the portal still fades it. Render thread only.
 */
public final class PortalPictures {
    /** A portal with a picture, as it was drawn this frame. */
    private record Placed(RenderTarget picture, float[] corners, Matrix4f transform, int bit) {
    }

    private static final List<TextureTarget> targets = new ArrayList<>();
    private static final Map<RenderWorldContext, RenderTarget> pictures = new IdentityHashMap<>();
    private static final List<Placed> placed = new ArrayList<>();
    private static final FogParams fog = new FogParams();
    @Nullable
    private static TextureTarget drawing;
    @Nullable
    private static Program program;
    /** Pictures put into portals since start (self-test). */
    public static int picturesPlaced;

    private PortalPictures() {
    }

    /** The target {@code Minecraft.getMainRenderTarget()} stands for while a picture is drawn, else null. */
    @Nullable
    public static RenderTarget current() {
        return drawing;
    }

    @Nullable
    static RenderTarget of(RenderWorldContext context) {
        return pictures.get(context);
    }

    static void beginFrame() {
        pictures.clear();
        placed.clear();
    }

    static void draw(Minecraft minecraft, RenderWorldContext context, float[] clear, BooleanSupplier world) {
        RenderTarget main = minecraft.getMainRenderTarget();
        int percent = AetherionConfig.portalRenderScale;
        float scale = percent >= 100 || percent <= 0 ? 1.0F : percent / 100.0F;
        int width = Math.max(1, Math.round(main.width * scale));
        int height = Math.max(1, Math.round(main.height * scale));
        int index = pictures.size();
        if (index == targets.size()) {
            targets.add(new TextureTarget(width, height, true, Minecraft.ON_OSX));
        }
        TextureTarget target = targets.get(index);
        if (target.width != width || target.height != height) {
            target.resize(width, height, Minecraft.ON_OSX);
        }
        if (!target.isStencilEnabled()) {
            target.enableStencil(); // the main framebuffer's depth format, so the pipeline fits both
        }
        target.setFilterMode(GL11C.GL_LINEAR);
        target.setClearColor(clear[0], clear[1], clear[2], 0.0F);
        target.clear(Minecraft.ON_OSX);
        drawing = target;
        boolean done;
        try {
            target.bindWrite(true);
            done = world.getAsBoolean();
        } finally {
            drawing = null;
            main.bindWrite(true);
        }
        if (done) {
            pictures.put(context, target);
        }
    }

    /** The picture as the world's colour at the portal, for what the pack blends over it; and noted for {@link #place}. */
    static void intoGbuffer(RenderTarget main, RenderTarget picture, float[] corners, Matrix4f transform, int bit) {
        if (program == null) {
            program = new Program();
        }
        fog.captureVanilla();
        PackPipelines.clearPortalPixels();
        PackPipelines.bindGbufferColor();
        program.draw(picture, corners, transform, main.width, main.height, null);
        main.bindWrite(false);
        PortalProgram.restoreVanillaState();
        placed.add(new Placed(picture, corners.clone(), new Matrix4f(transform), bit));
    }

    /** Only noted for {@link #place}: nothing of the player's world is before it. */
    static void cover(RenderTarget picture, float[] corners, Matrix4f transform, int bit) {
        if (program == null) {
            program = new Program();
        }
        fog.captureVanilla();
        placed.add(new Placed(picture, corners.clone(), new Matrix4f(transform), bit));
    }

    /** @return whether anything was drawn; the caller resets the state */
    static boolean place(RenderTarget main) {
        if (placed.isEmpty() || program == null) {
            return false;
        }
        main.bindWrite(true);
        GL11C.glEnable(GL11C.GL_STENCIL_TEST);
        GlStateManager._stencilOp(GL11C.GL_KEEP, GL11C.GL_KEEP, GL11C.GL_KEEP);
        RenderSystem.colorMask(true, true, true, false);
        RenderSystem.depthMask(false);
        RenderSystem.enableDepthTest();
        RenderSystem.depthFunc(GL11C.GL_LEQUAL); // the portal's plane is in the depth buffer, or what is in front of it
        RenderSystem.enablePolygonOffset();
        RenderSystem.polygonOffset(-1.0F, -2.0F);
        RenderSystem.disableCull();
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        for (Placed portal : placed) {
            GlStateManager._stencilFunc(GL11C.GL_EQUAL, portal.bit, 0xFF);
            program.draw(portal.picture, portal.corners, portal.transform, main.width, main.height, fog);
            picturesPlaced++;
        }
        RenderSystem.disableBlend();
        RenderSystem.polygonOffset(0.0F, 0.0F);
        RenderSystem.disablePolygonOffset();
        placed.clear();
        return true;
    }

    static void release() {
        targets.forEach(RenderTarget::destroyBuffers);
        targets.clear();
        pictures.clear();
        placed.clear();
        if (program != null) {
            program.close();
            program = null;
        }
    }

    /** The portal's surface showing the part of the picture behind it. */
    private static final class Program {
        private static final String VERTEX = """
                #version 330 core
                layout(location = 0) in vec3 position;
                uniform mat4 u_Transform;
                out vec3 v_Position;
                void main() {
                    v_Position = position;
                    gl_Position = u_Transform * vec4(position, 1.0);
                }
                """;
        private static final String FRAGMENT = """
                #version 330 core
                uniform sampler2D u_Picture;
                uniform vec2 u_Size;
                uniform vec2 u_Fog;
                in vec3 v_Position;
                layout(location = 0) out vec4 color;
                void main() {
                    float fog = u_Fog.y > u_Fog.x ? smoothstep(u_Fog.x, u_Fog.y, length(v_Position)) : 0.0;
                    color = vec4(texture(u_Picture, gl_FragCoord.xy / u_Size).rgb, 1.0 - fog);
                }
                """;
        private final int id;
        private final int transform;
        private final int size;
        private final int fogRange;
        private final int vertexArray = GL30C.glGenVertexArrays();
        private final int vertexBuffer = GL15C.glGenBuffers();

        Program() {
            id = GL20C.glCreateProgram();
            int[] types = {GL20C.GL_VERTEX_SHADER, GL20C.GL_FRAGMENT_SHADER};
            String[] texts = {VERTEX, FRAGMENT};
            int[] shaders = new int[2];
            for (int i = 0; i < 2; i++) {
                shaders[i] = GL20C.glCreateShader(types[i]);
                GL20C.glShaderSource(shaders[i], texts[i]);
                GL20C.glCompileShader(shaders[i]);
                GL20C.glAttachShader(id, shaders[i]);
            }
            GL20C.glLinkProgram(id);
            if (GL20C.glGetProgrami(id, GL20C.GL_LINK_STATUS) == 0) {
                throw new IllegalStateException("Portal picture shader failed: " + GL20C.glGetShaderInfoLog(shaders[0])
                        + GL20C.glGetShaderInfoLog(shaders[1]) + GL20C.glGetProgramInfoLog(id));
            }
            for (int shader : shaders) {
                GL20C.glDetachShader(id, shader);
                GL20C.glDeleteShader(shader);
            }
            transform = GL20C.glGetUniformLocation(id, "u_Transform");
            size = GL20C.glGetUniformLocation(id, "u_Size");
            fogRange = GL20C.glGetUniformLocation(id, "u_Fog");
            GL30C.glBindVertexArray(vertexArray);
            GL15C.glBindBuffer(GL15C.GL_ARRAY_BUFFER, vertexBuffer);
            GL15C.glBufferData(GL15C.GL_ARRAY_BUFFER, (long) PortalProgram.MAX_CORNERS * 3 * Float.BYTES, GL15C.GL_DYNAMIC_DRAW);
            GL20C.glEnableVertexAttribArray(0);
            GL20C.glVertexAttribPointer(0, 3, GL11C.GL_FLOAT, false, 3 * Float.BYTES, 0L);
            GL15C.glBindBuffer(GL15C.GL_ARRAY_BUFFER, 0);
            PortalProgram.restoreVanillaState();
        }

        void draw(RenderTarget picture, float[] corners, Matrix4f matrix, int width, int height, @Nullable FogParams between) {
            GlStateManager._glUseProgram(id);
            try (MemoryStack stack = MemoryStack.stackPush()) {
                FloatBuffer m = stack.mallocFloat(16);
                GL20C.glUniformMatrix4fv(transform, false, matrix.get(m));
            }
            GL20C.glUniform2f(size, width, height);
            GL20C.glUniform2f(fogRange, between == null ? 0.0F : between.start, between == null ? 0.0F : between.end);
            GlStateManager._activeTexture(GL13C.GL_TEXTURE0);
            GlStateManager._bindTexture(picture.getColorTextureId());
            GL30C.glBindVertexArray(vertexArray);
            GL15C.glBindBuffer(GL15C.GL_ARRAY_BUFFER, vertexBuffer);
            GL15C.glBufferSubData(GL15C.GL_ARRAY_BUFFER, 0L, corners);
            GL15C.glBindBuffer(GL15C.GL_ARRAY_BUFFER, 0);
            GL11C.glDrawArrays(GL11C.GL_TRIANGLE_FAN, 0, corners.length / 3);
            GlStateManager._bindTexture(0);
            GlStateManager._glUseProgram(0);
            PortalProgram.restoreVanillaState();
        }

        void close() {
            GL20C.glDeleteProgram(id);
            GL15C.glDeleteBuffers(vertexBuffer);
            GL30C.glDeleteVertexArrays(vertexArray);
        }
    }
}
