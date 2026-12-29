package com.NiceMan9018.AetherionCore.aetherion_core.mixin.render;

import com.NiceMan9018.AetherionCore.aetherion_core.gpu.buffer.ImmediateUploads;
import com.NiceMan9018.AetherionCore.aetherion_core.gpu.buffer.StreamRing;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.MeshData;
import com.mojang.blaze3d.vertex.VertexBuffer;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.mojang.blaze3d.vertex.VertexFormatElement;
import java.nio.ByteBuffer;
import java.util.List;
import javax.annotation.Nullable;
import org.lwjgl.PointerBuffer;
import org.lwjgl.opengl.GL11C;
import org.lwjgl.opengl.GL15C;
import org.lwjgl.opengl.GL44C;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Phase 7.4b: a format's immediate-draw buffer ({@link ImmediateUploads}) takes its vertices, and its
 * sorted indices, from the stream ring. The vertex array's attributes keep vanilla's layout; one
 * {@code glBindVertexBuffers} per draw moves their bindings to the mesh's place in the ring. When the
 * ring is full or streaming is off, the attributes are pointed back at the buffer's own storage and
 * vanilla's upload runs.
 */
@Mixin(VertexBuffer.class)
public abstract class VertexBufferMixin implements ImmediateUploads.Immediate {
    @Shadow
    private int vertexBufferId;
    @Shadow
    @Nullable
    private VertexFormat format;
    @Shadow
    @Nullable
    private RenderSystem.AutoStorageIndexBuffer sequentialIndices;
    @Shadow
    private VertexFormat.IndexType indexType;
    @Shadow
    private int indexCount;
    @Shadow
    private VertexFormat.Mode mode;

    @Shadow
    public abstract boolean isInvalid();

    /** This is a format's immediate-draw buffer (set by {@code VertexFormatMixin}). */
    @Unique
    private boolean aetherion$immediate;
    /** The attributes' bindings point into the stream ring. */
    @Unique
    private boolean aetherion$streamed;
    /** The bound element buffer is the ring, from {@link #aetherion$indexOffset}. */
    @Unique
    private boolean aetherion$ringIndices;
    @Unique
    private long aetherion$indexOffset;

    @Override
    public void aetherion$markImmediate() {
        aetherion$immediate = true;
    }

    @Inject(method = "upload", at = @At("HEAD"), cancellable = true)
    private void aetherion$stream(MeshData mesh, CallbackInfo ci) {
        if (!aetherion$immediate || isInvalid()) {
            return;
        }
        StreamRing ring = ImmediateUploads.active() ? ImmediateUploads.ring() : null;
        if (ring != null && aetherion$upload(ring, mesh)) {
            ImmediateUploads.streamedDraws++;
            ci.cancel();
            return;
        }
        if (ring != null) {
            ImmediateUploads.fallbackDraws++;
        }
        if (aetherion$streamed) {
            // Vanilla re-describes the attributes only when the format changes: point them back here.
            GlStateManager._glBindBuffer(GL15C.GL_ARRAY_BUFFER, vertexBufferId);
            if (format != null) {
                format.setupBufferState();
            }
            aetherion$streamed = false;
        }
        aetherion$ringIndices = false; // sequentialIndices is null after ring indices, so vanilla binds its own
    }

    @Unique
    private boolean aetherion$upload(StreamRing ring, MeshData mesh) {
        MeshData.DrawState state = mesh.drawState();
        VertexFormat newFormat = state.format();
        ByteBuffer vertices = mesh.vertexBuffer();
        ByteBuffer indices = mesh.indexBuffer();
        long vertexBytes = vertices.remaining();
        long vertexOffset = ring.reserve(vertexBytes, 16L);
        long indexOffset = indices == null || vertexOffset < 0L ? -1L : ring.reserve(indices.remaining(), 16L);
        if (vertexOffset < 0L || indices != null && indexOffset < 0L) {
            return false; // the frame's segment is full: vanilla's upload this time, a larger ring next frame
        }
        MemoryUtil.memCopy(MemoryUtil.memAddress(vertices), ring.address(vertexOffset), vertexBytes);
        if (!aetherion$streamed || !newFormat.equals(format)) {
            if (format != null && !newFormat.equals(format)) {
                format.clearBufferState();
            }
            // Vanilla's attribute layout (binding i = attribute i); the bindings are moved below.
            GlStateManager._glBindBuffer(GL15C.GL_ARRAY_BUFFER, ring.buffer());
            newFormat.setupBufferState();
            format = newFormat;
            aetherion$streamed = true;
        }
        aetherion$bindVertices(ring.buffer(), vertexOffset, newFormat);
        if (indices != null) {
            MemoryUtil.memCopy(MemoryUtil.memAddress(indices), ring.address(indexOffset), indices.remaining());
            GlStateManager._glBindBuffer(GL15C.GL_ELEMENT_ARRAY_BUFFER, ring.buffer());
            sequentialIndices = null;
            aetherion$ringIndices = true;
            aetherion$indexOffset = indexOffset;
            ImmediateUploads.ringIndexDraws++;
        } else {
            RenderSystem.AutoStorageIndexBuffer shared = RenderSystem.getSequentialBuffer(state.mode());
            if (shared != sequentialIndices || !shared.hasStorage(state.indexCount())) {
                shared.bind(state.indexCount());
            }
            sequentialIndices = shared;
            aetherion$ringIndices = false;
        }
        indexCount = state.indexCount();
        indexType = state.indexType();
        mode = state.mode();
        mesh.close();
        return true;
    }

    /** Binding i (attribute i, as vanilla's {@code glVertexAttribPointer} set it) = the ring at the mesh's offset + element i's offset. */
    @Unique
    private static void aetherion$bindVertices(int buffer, long offset, VertexFormat format) {
        List<VertexFormatElement> elements = format.getElements();
        int count = elements.size();
        int stride = format.getVertexSize();
        try (MemoryStack stack = MemoryStack.stackPush()) {
            java.nio.IntBuffer buffers = stack.mallocInt(count);
            PointerBuffer offsets = stack.mallocPointer(count);
            java.nio.IntBuffer strides = stack.mallocInt(count);
            for (int i = 0; i < count; i++) {
                buffers.put(i, buffer);
                offsets.put(i, offset + format.getOffset(elements.get(i)));
                strides.put(i, stride);
            }
            GL44C.glBindVertexBuffers(0, buffers, offsets, strides);
        }
    }

    @WrapOperation(method = "draw", at = @At(value = "INVOKE", target = "Lcom/mojang/blaze3d/systems/RenderSystem;drawElements(III)V"))
    private void aetherion$drawFromRing(int glMode, int count, int glType, Operation<Void> original) {
        if (aetherion$ringIndices) {
            RenderSystem.assertOnRenderThread();
            GL11C.glDrawElements(glMode, count, glType, aetherion$indexOffset);
        } else {
            original.call(glMode, count, glType);
        }
    }
}
