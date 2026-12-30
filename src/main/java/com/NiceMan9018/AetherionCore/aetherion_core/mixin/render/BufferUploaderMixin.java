package com.NiceMan9018.AetherionCore.aetherion_core.mixin.render;

import com.NiceMan9018.AetherionCore.aetherion_core.shader.geometry.DrawIdRuns;
import com.NiceMan9018.AetherionCore.aetherion_core.shader.geometry.MidTexCoords;
import com.NiceMan9018.AetherionCore.aetherion_core.shader.pipeline.PackPipelines;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferUploader;
import com.mojang.blaze3d.vertex.MeshData;
import com.mojang.blaze3d.vertex.VertexBuffer;
import net.minecraft.client.renderer.ShaderInstance;
import org.joml.Matrix4f;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * A mesh drawn with a pack program gets per-vertex data vanilla's vertices do not carry, as vertex
 * attributes on the format's shared vertex array, for that draw only: its recorded draw ids (Phase
 * 7.3) and its quads' texture centres and tangents, {@code mc_midTexCoord} and {@code at_tangent}.
 */
@Mixin(BufferUploader.class)
public abstract class BufferUploaderMixin {
    /** Vanilla's upload closes the mesh: the quad centres are read just before it. */
    @WrapOperation(method = "_drawWithShader", at = @At(value = "INVOKE",
            target = "Lcom/mojang/blaze3d/vertex/BufferUploader;upload(Lcom/mojang/blaze3d/vertex/MeshData;)Lcom/mojang/blaze3d/vertex/VertexBuffer;"))
    private static VertexBuffer aetherion$midTexCoords(MeshData mesh, Operation<VertexBuffer> original) {
        if (PackPipelines.readsQuadData(RenderSystem.getShader())) {
            MidTexCoords.capture(mesh);
        }
        return original.call(mesh);
    }

    @WrapOperation(method = "_drawWithShader", at = @At(value = "INVOKE",
            target = "Lcom/mojang/blaze3d/vertex/VertexBuffer;drawWithShader(Lorg/joml/Matrix4f;Lorg/joml/Matrix4f;Lnet/minecraft/client/renderer/ShaderInstance;)V"))
    private static void aetherion$drawIds(VertexBuffer buffer, Matrix4f modelView, Matrix4f projection, ShaderInstance shader,
                                          Operation<Void> original, @Local(argsOnly = true) MeshData mesh) {
        boolean extended = PackPipelines.isPackProgram(shader);
        if (!extended && !com.NiceMan9018.AetherionCore.aetherion_core.nativepack.NativePacks.readsMobs(shader)) {
            original.call(buffer, modelView, projection, shader);
            return;
        }
        DrawIdRuns runs = ((DrawIdRuns.Holder) mesh).aetherion$drawIdRuns();
        boolean ids = runs != null && runs.runs() > 0;
        if (ids) {
            runs.bind(mesh.drawState().vertexCount());
        }
        boolean mid = extended && MidTexCoords.bind();
        try {
            original.call(buffer, modelView, projection, shader);
        } finally {
            if (ids) {
                DrawIdRuns.unbind();
            }
            if (mid) {
                MidTexCoords.unbind();
            }
        }
    }
}
