package com.NiceMan9018.AetherionCore.aetherion_core.nativepack;

import com.NiceMan9018.AetherionCore.aetherion_core.Aetherion_core;
import com.NiceMan9018.AetherionCore.aetherion_core.shader.geometry.DrawIds;
import com.NiceMan9018.AetherionCore.aetherion_core.shader.pipeline.FramebufferBinding;
import com.NiceMan9018.AetherionCore.aetherion_core.shader.pipeline.PackTargetShader;
import com.NiceMan9018.AetherionCore.aetherion_core.shader.pipeline.PrelinkedProgram;
import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.platform.Window;
import com.mojang.blaze3d.shaders.ProgramManager;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.VertexFormat;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.FloatBuffer;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.server.packs.resources.ResourceProvider;
import org.joml.Matrix4f;
import org.lwjgl.opengl.GL11C;
import org.lwjgl.opengl.GL13C;
import org.lwjgl.opengl.GL20C;
import org.lwjgl.opengl.GL30C;
import org.lwjgl.system.MemoryStack;

/**
 * One of a pack's geometry programs in the shape the game draws with, so everything that asks
 * {@code RenderSystem.getShader()} draws into the pack's textures without knowing it. Render thread.
 */
final class GeometryShader extends ShaderInstance implements PackTargetShader {
    /** The game's constructor wants sources to compile; the program is linked already ({@link PrelinkedProgram}). */
    private static final Map<String, byte[]> PLACEHOLDER = Map.of(
            "shaders/core/native.json", bytes("{\"vertex\":\"" + Aetherion_core.MODID + ":native\",\"fragment\":\"" + Aetherion_core.MODID
                    + ":native\",\"samplers\":[],\"uniforms\":[]}"),
            "shaders/core/native.vsh", bytes("#version 150\nvoid main() { gl_Position = vec4(0.0); }\n"),
            "shaders/core/native.fsh", bytes("#version 150\nvoid main() { }\n"));

    private final NativePipeline pipeline;
    final DrawKind kind;
    /** The targets drawn into; empty: the shadow map. */
    final List<String> outputs;
    /**
     * Drawn over a surface that is there already and only changes its colour: enchantments, cracks and outlines.
     * Enchantments may also change the second of two whole numbers, for their strength.
     */
    private final boolean onlyColor;
    /** Where the uniforms of {@code vertex.glsl} and {@code fragment.glsl} are; -1 for one the program does not use. */
    private final int modelViewAt = at("aetherion_modelView");
    private final int projectionAt = at("aetherion_projection");
    private final int textureMatrixAt = at("aetherion_textureMatrix");
    private final int tintAt = at("aetherion_tint");
    private final int lineAt = at("aetherion_line");
    private final int alphaCutoffAt = at("aetherion_alphaCutoff");
    private final int handAt = at("aetherion_hand");
    /** It is told which mob each vertex belongs to. */
    final boolean readsMobs = GL20C.glGetAttribLocation(getId(), "aetherion_DrawIds") >= 0;
    private final Matrix4f modelView = new Matrix4f();
    private final Matrix4f projection = new Matrix4f();
    /** Of {@link #outputs}, as long as {@link #framebufferVersion} is the pipeline's. */
    int framebuffer;
    int framebufferVersion = -1;
    /** Set for each draw: what the replaced shader leaves out. */
    float alphaCutoff;

    private GeometryShader(ResourceProvider provider, VertexFormat format, NativePipeline pipeline, DrawKind kind, List<String> outputs)
            throws IOException {
        super(provider, ResourceLocation.fromNamespaceAndPath(Aetherion_core.MODID, "native"), format);
        this.pipeline = pipeline;
        this.kind = kind;
        this.outputs = outputs;
        this.onlyColor = kind == DrawKind.GLINT || kind == DrawKind.CRUMBLING || kind == DrawKind.LINES;
    }

    private int at(String uniform) {
        return GL20C.glGetUniformLocation(getId(), uniform);
    }

    /** Takes over a linked program. */
    static GeometryShader wrap(int program, VertexFormat format, NativePipeline pipeline, DrawKind kind, List<String> outputs) {
        var resources = Minecraft.getInstance().getVanillaPackResources();
        ResourceProvider provider = location -> {
            byte[] bytes = PLACEHOLDER.get(location.getPath());
            return bytes == null ? Optional.empty() : Optional.of(new Resource(resources, () -> new ByteArrayInputStream(bytes)));
        };
        PrelinkedProgram.pending = program;
        try {
            return new GeometryShader(provider, format, pipeline, kind, outputs);
        } catch (IOException | RuntimeException e) {
            GL20C.glDeleteProgram(program);
            throw new IllegalStateException("the program for " + kind + " could not be used: " + e.getMessage(), e);
        } finally {
            PrelinkedProgram.pending = 0;
        }
    }

    private static byte[] bytes(String text) {
        return text.getBytes(StandardCharsets.UTF_8);
    }

    @Override
    public void setDefaultUniforms(VertexFormat.Mode mode, Matrix4f modelView, Matrix4f projection, Window window) {
        this.modelView.set(modelView);
        this.projection.set(projection);
    }

    /** Not the game's: that one keeps a blend mode per shader, which would undo the one the draw has set. */
    @Override
    public void apply() {
        ProgramManager.glUseProgram(getId());
        pipeline.bindForDraw(this);
        int unit = GlStateManager._getActiveTexture();
        RenderSystem.activeTexture(GL13C.GL_TEXTURE0);
        RenderSystem.bindTexture(RenderSystem.getShaderTexture(0));
        RenderSystem.activeTexture(unit);
        try (MemoryStack stack = MemoryStack.stackPush()) {
            FloatBuffer matrix = stack.mallocFloat(16);
            set(modelViewAt, modelView, matrix);
            set(projectionAt, projection, matrix);
            set(textureMatrixAt, RenderSystem.getTextureMatrix(), matrix);
        }
        if (tintAt >= 0) {
            float[] color = RenderSystem.getShaderColor();
            float strength = kind == DrawKind.GLINT ? RenderSystem.getShaderGlintAlpha() : 1.0F;
            GL20C.glUniform4f(tintAt, color[0] * strength, color[1] * strength, color[2] * strength, color[3]);
        }
        if (lineAt >= 0) {
            GL20C.glUniform3f(lineAt, pipeline.width(), pipeline.height(), RenderSystem.getShaderLineWidth());
        }
        if (alphaCutoffAt >= 0) {
            GL20C.glUniform1f(alphaCutoffAt, alphaCutoff);
        }
        if (handAt >= 0) {
            GL20C.glUniform1i(handAt, pipeline.drawsHand() ? 1 : 0);
        }
        if (readsMobs) {
            DrawIds.applyConstant();
        }
        if (outputs.size() > 1) {
            if (kind == DrawKind.GLOW) {
                // Before there is light nothing can be added to it: what glows covers the colour below, by its opacity.
                RenderSystem.blendFuncSeparate(GL11C.GL_ONE, GL11C.GL_ONE_MINUS_SRC_ALPHA, GL11C.GL_ONE, GL11C.GL_ONE_MINUS_SRC_ALPHA);
            } else if (kind == DrawKind.GLINT) {
                // Nor can a shimmer: its alpha takes the place of the colour's, for the pack to add its light later.
                RenderSystem.blendFuncSeparate(GL11C.GL_SRC_COLOR, GL11C.GL_ONE, GL11C.GL_ONE, GL11C.GL_ZERO);
            }
        }
        // Blending is for the first output, the colour; what is known about the surface is replaced, or stays.
        for (int i = 1; i < outputs.size(); i++) {
            if (onlyColor) {
                GL30C.glColorMaski(i, false, kind == DrawKind.GLINT && pipeline.holdsNumbers(outputs.get(i)), false, false);
            } else {
                GL30C.glDisablei(GL11C.GL_BLEND, i); // until blending is next switched on, which is for all outputs
            }
        }
    }

    private static void set(int at, Matrix4f value, FloatBuffer scratch) {
        if (at >= 0) {
            GL20C.glUniformMatrix4fv(at, false, value.get(scratch));
        }
    }

    @Override
    public void clear() {
        for (int i = 1; onlyColor && i < outputs.size(); i++) {
            GL30C.glColorMaski(i, true, true, true, true);
        }
        FramebufferBinding.afterPackDraw(); // the game's own framebuffer comes back before anything else draws
    }
}
