package com.NiceMan9018.AetherionCore.aetherion_core.mixin.render;

import com.NiceMan9018.AetherionCore.aetherion_core.shader.geometry.DrawIdRuns;
import com.NiceMan9018.AetherionCore.aetherion_core.shader.geometry.DrawIds;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.mojang.blaze3d.vertex.MeshData;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Phase 7.3: a builder opened on the render thread while a pack draws the world records at which
 * vertex the draw ids change ({@link DrawIdRuns#markOpen}); its mesh carries them to the draw.
 */
@Mixin(BufferBuilder.class)
public abstract class BufferBuilderMixin implements DrawIdRuns.Holder, com.NiceMan9018.AetherionCore.aetherion_core.gpu.vertex.FastQuadWriter.Facing {
    @Shadow
    private int vertices;

    @Unique
    private DrawIdRuns aetherion$runs;

    @Unique
    private boolean aetherion$culled;

    @Override
    public boolean aetherion$culled() {
        return aetherion$culled;
    }

    @Override
    public void aetherion$setCulled() {
        aetherion$culled = true;
    }

    @Inject(method = "<init>", at = @At("RETURN"))
    private void aetherion$openIds(ByteBufferBuilder buffer, VertexFormat.Mode mode, VertexFormat format, CallbackInfo ci) {
        // Render thread only: chunk meshing fills builders on worker threads.
        if (DrawIds.recording() && RenderSystem.isOnRenderThread()) {
            aetherion$runs = DrawIdRuns.open(this);
        }
    }

    @Inject(method = "build", at = @At("RETURN"))
    private void aetherion$passIds(CallbackInfoReturnable<MeshData> cir) {
        MeshData mesh = cir.getReturnValue();
        if (aetherion$runs != null) {
            if (mesh != null) {
                ((DrawIdRuns.Holder) mesh).aetherion$setDrawIdRuns(aetherion$runs);
            }
            DrawIdRuns.closed(this);
            aetherion$runs = null;
        }
    }

    @Override
    public DrawIdRuns aetherion$drawIdRuns() {
        return aetherion$runs;
    }

    @Override
    public void aetherion$setDrawIdRuns(DrawIdRuns runs) {
        aetherion$runs = runs;
    }

    @Override
    public int aetherion$vertexCount() {
        return vertices;
    }
}
