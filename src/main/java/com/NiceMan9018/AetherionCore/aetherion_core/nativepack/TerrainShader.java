package com.NiceMan9018.AetherionCore.aetherion_core.nativepack;

import com.NiceMan9018.AetherionCore.aetherion_core.gpu.draw.TerrainGpu;
import com.NiceMan9018.AetherionCore.aetherion_core.shader.pipeline.FramebufferBinding;
import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.shaders.ProgramManager;
import com.mojang.blaze3d.systems.RenderSystem;
import java.util.List;
import javax.annotation.Nullable;
import net.minecraft.client.Minecraft;
import net.minecraft.world.inventory.InventoryMenu;
import org.joml.Matrix4f;
import org.lwjgl.opengl.GL11C;
import org.lwjgl.opengl.GL13C;
import org.lwjgl.opengl.GL20C;
import org.lwjgl.opengl.GL30C;
import org.lwjgl.system.MemoryStack;

/** One of a pack's programs for Aetherion's own terrain. */
final class TerrainShader implements TerrainGpu.CompactProgram, AutoCloseable {
    private final int program;
    /** Where the uniforms of {@code vertex.glsl} are. */
    private final int modelViewAt;
    private final int projectionAt;
    private final int regionOffsetAt;
    private final int clipPlaneAt;
    private final NativePipeline pipeline;
    private final List<String> outputs;

    TerrainShader(int program, NativePipeline pipeline, List<String> outputs) {
        this.program = program;
        modelViewAt = GL20C.glGetUniformLocation(program, "aetherion_modelView");
        projectionAt = GL20C.glGetUniformLocation(program, "aetherion_projection");
        regionOffsetAt = GL20C.glGetUniformLocation(program, "aetherion_regionOffset");
        clipPlaneAt = GL20C.glGetUniformLocation(program, "aetherion_clipPlane");
        this.pipeline = pipeline;
        this.outputs = outputs;
    }

    @Override
    public void begin(Matrix4f modelView, Matrix4f projection, @Nullable float[] clipPlane) {
        ProgramManager.glUseProgram(program);
        pipeline.bindTargets(outputs);
        int unit = GlStateManager._getActiveTexture();
        RenderSystem.activeTexture(GL13C.GL_TEXTURE0);
        RenderSystem.bindTexture(Minecraft.getInstance().getTextureManager().getTexture(InventoryMenu.BLOCK_ATLAS).getId());
        RenderSystem.activeTexture(unit);
        try (MemoryStack stack = MemoryStack.stackPush()) {
            var matrix = stack.mallocFloat(16);
            GL20C.glUniformMatrix4fv(modelViewAt, false, modelView.get(matrix));
            GL20C.glUniformMatrix4fv(projectionAt, false, projection.get(matrix));
        }
        if (clipPlane != null) {
            GL20C.glUniform4f(clipPlaneAt, clipPlane[0], clipPlane[1], clipPlane[2], clipPlane[3]);
        } else {
            GL20C.glUniform4f(clipPlaneAt, 0.0F, 0.0F, 0.0F, 1.0F);
        }
        for (int i = 1; i < outputs.size(); i++) {
            GL30C.glDisablei(GL11C.GL_BLEND, i); // blending is for the first output, as in GeometryShader
        }
    }

    @Override
    public int regionOffset() {
        return regionOffsetAt;
    }

    @Override
    public void end() {
        FramebufferBinding.afterPackDraw();
    }

    @Override
    public void close() {
        GL20C.glDeleteProgram(program);
    }
}
