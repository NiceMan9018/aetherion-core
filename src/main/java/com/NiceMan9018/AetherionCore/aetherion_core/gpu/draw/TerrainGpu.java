package com.NiceMan9018.AetherionCore.aetherion_core.gpu.draw;

import com.NiceMan9018.AetherionCore.aetherion_core.chunk.FogParams;
import com.NiceMan9018.AetherionCore.aetherion_core.chunk.TerrainLayer;
import com.NiceMan9018.AetherionCore.aetherion_core.core.GlCapabilities;
import com.NiceMan9018.AetherionCore.aetherion_core.core.frame.FrameSync;
import com.NiceMan9018.AetherionCore.aetherion_core.gpu.buffer.DeviceArena;
import com.NiceMan9018.AetherionCore.aetherion_core.gpu.buffer.IndirectCommandBuffer;
import com.NiceMan9018.AetherionCore.aetherion_core.gpu.buffer.SharedQuadIndexBuffer;
import com.NiceMan9018.AetherionCore.aetherion_core.gpu.buffer.UploadRing;
import com.NiceMan9018.AetherionCore.aetherion_core.gpu.vertex.TerrainFormat;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.VertexBuffer;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.NiceMan9018.AetherionCore.aetherion_core.nativepack.NativePacks;
import com.NiceMan9018.AetherionCore.aetherion_core.shader.TerrainLighting;
import com.NiceMan9018.AetherionCore.aetherion_core.shader.pipeline.PackPipelines;
import net.minecraft.client.Minecraft;
import java.nio.FloatBuffer;
import javax.annotation.Nullable;
import net.minecraft.client.renderer.ShaderInstance;
import org.joml.Matrix4f;
import org.lwjgl.opengl.GL11C;
import org.lwjgl.opengl.GL13C;
import org.lwjgl.opengl.GL15C;
import org.lwjgl.opengl.GL20C;
import org.lwjgl.opengl.GL30C;
import org.lwjgl.opengl.GL32C;
import org.lwjgl.opengl.GL40C;
import org.lwjgl.opengl.GL43C;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;
import org.lwjgl.system.Pointer;

/**
 * GPU side of one world's terrain: the vertex arena, shared index buffer, vertex array, programs and
 * the per-frame command arrays. Render thread only.
 *
 * <p>Draw commands are built once per frame into native {@code counts}/{@code baseVertices} arrays.
 * Tier A copies them into the mapped indirect buffer and draws each region with one
 * {@code glMultiDrawElementsIndirect}; tier B, and tier A where {@link DrawMethod} says so, passes the arrays to
 * {@code glMultiDrawElementsBaseVertex}.
 */
public final class TerrainGpu implements AutoCloseable {
    private static final long UPLOAD_SEGMENT_BYTES = 16L << 20;
    private static final int INITIAL_ARENA_VERTICES = 1 << 20;

    public final GlCapabilities.Tier tier;
    public final boolean modern;
    /** Extended 36-byte vertices: the player's world while a shader pack draws it (Phase 4b.5b). */
    public final boolean extended;
    public final int stride;
    /** The meshes carry their occlusion in the opacity and no shade by direction (a pack in Aetherion's format). */
    private final boolean separateAo;
    @Nullable
    private final FrameSync sync;
    @Nullable
    private final UploadRing ring;
    public final DeviceArena arena;
    public final SharedQuadIndexBuffer indices;
    private final int vertexArray;
    private final TerrainProgram[] programs = new TerrainProgram[TerrainLayer.COUNT];

    /** One view's draw commands (native, reused), plus its indirect buffer on tier A. */
    private static final class Commands implements AutoCloseable {
        long counts;
        long baseVertices;
        long indexPointers;
        int capacity;
        int count;
        @Nullable
        final IndirectCommandBuffer indirect;

        Commands(boolean modern) {
            indirect = modern ? new IndirectCommandBuffer() : null;
        }

        @Override
        public void close() {
            if (indirect != null) {
                indirect.close();
            }
            MemoryUtil.nmemFree(counts);
            MemoryUtil.nmemFree(baseVertices);
            MemoryUtil.nmemFree(indexPointers);
            counts = baseVertices = indexPointers = 0L;
        }
    }

    /** The camera's commands, and the shadow pass's (Phase 4b.5d), which are rebuilt every frame. */
    private final Commands mainCommands;
    private final Commands shadowCommands;
    /** The set being built and drawn: {@link #selectCommands}. */
    private Commands commands;

    public TerrainGpu(GlCapabilities.Tier tier, boolean extended) {
        this.tier = tier;
        this.extended = extended;
        this.stride = TerrainFormat.stride(extended);
        this.separateAo = !extended && TerrainLighting.separateAo();
        this.modern = tier == GlCapabilities.Tier.MODERN;
        this.sync = modern ? new FrameSync() : null;
        this.ring = modern ? new UploadRing(sync, UPLOAD_SEGMENT_BYTES) : null;
        this.mainCommands = new Commands(modern);
        this.shadowCommands = new Commands(modern);
        this.commands = mainCommands;
        this.arena = new DeviceArena(modern, ring, stride, INITIAL_ARENA_VERTICES);
        this.indices = new SharedQuadIndexBuffer();
        this.indices.ensureCapacity(1 << 14);
        this.vertexArray = GL30C.glGenVertexArrays();
        describeVertexArray();
        this.arena.onReallocate(this::describeVertexArray);
        for (TerrainLayer layer : TerrainLayer.VALUES) {
            programs[layer.ordinal()] = new TerrainProgram(layer.alphaCutoff);
        }
        ensureCommandCapacity(1 << 14);
    }

    /** A program for the compact vertex that is not this class's own: a pack in Aetherion's format. */
    public interface CompactProgram {
        /** Binds the program with its targets, textures and matrices. */
        void begin(Matrix4f modelView, Matrix4f projection, @Nullable float[] clipPlane);

        /** Where the region's offset from the camera goes. */
        int regionOffset();

        void end();
    }

    /** Switches building and drawing between the camera's commands and the shadow pass's. */
    public void selectCommands(boolean shadow) {
        commands = shadow ? shadowCommands : mainCommands;
    }

    private void describeVertexArray() {
        GL30C.glBindVertexArray(vertexArray);
        GL15C.glBindBuffer(GL15C.GL_ARRAY_BUFFER, arena.buffer());
        TerrainFormat.describeAttributes(extended);
        GL15C.glBindBuffer(GL15C.GL_ELEMENT_ARRAY_BUFFER, indices.buffer());
        GL15C.glBindBuffer(GL15C.GL_ARRAY_BUFFER, 0);
        VertexBuffer.unbind();
    }

    /** Start of a frame: rotates the fenced segments (tier A). */
    public void beginFrame() {
        if (sync != null) {
            sync.advance();
        }
        arena.step();
    }

    /**
     * Waits until this frame's part of the ring is free, as the first upload would. Before the time for uploads
     * starts: a graphics card that is behind used all of it up, and only a few sections a frame got through.
     */
    public void awaitUploads() {
        if (sync != null) {
            sync.awaitCurrent();
        }
    }

    /** Clears the command arrays before they are rebuilt (they are kept when the view did not change). */
    public void resetCommands() {
        commands.count = 0;
    }

    // ------------------------------------------------------------------ command building

    public void ensureCommandCapacity(int needed) {
        Commands c = commands;
        if (needed <= c.capacity) {
            return;
        }
        int capacity = Math.max(needed, c.capacity * 2);
        c.counts = MemoryUtil.nmemRealloc(c.counts, 4L * capacity);
        c.baseVertices = MemoryUtil.nmemRealloc(c.baseVertices, 4L * capacity);
        long oldPointers = c.indexPointers;
        c.indexPointers = MemoryUtil.nmemCalloc(capacity, Pointer.POINTER_SIZE); // every draw starts at index 0
        MemoryUtil.nmemFree(oldPointers);
        c.capacity = capacity;
    }

    public int commandCount() {
        return commands.count;
    }

    /** The camera's command {@code index}: its base vertex (tests: which section it draws). */
    public int mainCommandBaseVertex(int index) {
        return MemoryUtil.memGetInt(mainCommands.baseVertices + 4L * index);
    }

    public void addCommand(int quads, int baseVertex) {
        Commands c = commands;
        if (c.count == c.capacity) {
            ensureCommandCapacity(c.count + 1);
        }
        MemoryUtil.memPutInt(c.counts + 4L * c.count, quads * 6);
        MemoryUtil.memPutInt(c.baseVertices + 4L * c.count, baseVertex);
        c.count++;
    }

    /** Called when the commands were rebuilt; tier A uploads them into the indirect buffer. */
    public void finishCommands() {
        Commands c = commands;
        if (c.indirect != null && !DrawMethod.direct() && c.count > 0) {
            c.indirect.write(c.counts, c.baseVertices, c.count);
        }
    }

    // ------------------------------------------------------------------ drawing

    /**
     * Binds the program for {@code layer} and the vanilla state the RenderType just set up (block atlas,
     * shader color). Call {@link #drawRegion} per region, then {@link #endLayer}.
     *
     * @param fog       the fog of the world being drawn
     * @param lightmap  lightmap texture id, or 0 for the one vanilla bound (the player's world)
     * @param clipPlane camera-relative plane (a, b, c, d); vertices with a·x + b·y + c·z + d < 0 are clipped
     *                  when {@code GL_CLIP_DISTANCE0} is enabled. Null means no plane.
     */
    public void beginLayer(TerrainLayer layer, Matrix4f modelView, Matrix4f projection, FogParams fog, int lightmap,
                           @Nullable float[] clipPlane) {
        CompactProgram outside = extended ? null : NativePacks.terrainProgram(layer);
        if (outside != null) {
            beginCompact(outside, modelView, projection, clipPlane);
            return;
        }
        ShaderInstance routed = extended && PackPipelines.routing ? PackPipelines.terrainShader(layer.vanillaShader()) : null;
        if (routed != null) {
            beginPackLayer(routed, modelView, projection, clipPlane);
            return;
        }
        beginOwnLayer(layer, modelView, projection, fog, lightmap, clipPlane);
    }

    /** With Aetherion's own program: no shader pack draws this layer. */
    private void beginOwnLayer(TerrainLayer layer, Matrix4f modelView, Matrix4f projection, FogParams fog, int lightmap,
                               @Nullable float[] clipPlane) {
        TerrainProgram program = programs[layer.ordinal()];
        GL20C.glUseProgram(program.id);
        try (MemoryStack stack = MemoryStack.stackPush()) {
            FloatBuffer matrix = stack.mallocFloat(16);
            GL20C.glUniformMatrix4fv(program.modelView, false, modelView.get(matrix));
            GL20C.glUniformMatrix4fv(program.projection, false, projection.get(matrix));
        }
        float[] color = RenderSystem.getShaderColor();
        GL20C.glUniform1i(program.fogShape, fog.shape.getIndex());
        GL20C.glUniform1f(program.fogStart, fog.start);
        GL20C.glUniform1f(program.fogEnd, fog.end);
        GL20C.glUniform4f(program.fogColor, fog.color[0], fog.color[1], fog.color[2], fog.color[3]);
        GL20C.glUniform4f(program.colorModulator, color[0], color[1], color[2], color[3]);
        setClipPlane(program.clipPlane, clipPlane);
        // Meshes made for a pack in Aetherion's format carry their occlusion in the opacity.
        GL20C.glUniform1i(program.separateAo, separateAo ? 1 : 0);
        bindTextures(program, lightmap);
        bindMeshes();
        currentProgram = program;
    }

    private static void bindTextures(TerrainProgram program, int lightmap) {
        // Same texture units vanilla's terrain shaders use: Sampler0 -> 0, Sampler2 -> 1.
        GL20C.glUniform1i(program.blockTex, 0);
        GL20C.glUniform1i(program.lightTex, 1);
        int atlas = RenderSystem.getShaderTexture(0);
        RenderSystem.activeTexture(GL13C.GL_TEXTURE1);
        RenderSystem.bindTexture(lightmap != 0 ? lightmap : RenderSystem.getShaderTexture(2));
        RenderSystem.activeTexture(GL13C.GL_TEXTURE0);
        RenderSystem.bindTexture(atlas);
    }

    private static final float[] CLIP_NOTHING = {0.0F, 0.0F, 0.0F, 1.0F};

    /** The exit plane of a portal world, or one that keeps everything. */
    private static void setClipPlane(int location, @Nullable float[] plane) {
        if (location >= 0) {
            GL20C.glUniform4fv(location, plane != null ? plane : CLIP_NOTHING);
        }
    }

    /** What every way of drawing takes the vertices and, when drawn indirectly, the commands from. */
    private void bindMeshes() {
        GL30C.glBindVertexArray(vertexArray);
        if (commands.indirect != null) {
            GL15C.glBindBuffer(GL40C.GL_DRAW_INDIRECT_BUFFER, commands.indirect.buffer());
        }
    }

    /**
     * Draws the following regions with a shader pack's program compiled for this vertex (GlslPatcher's
     * Aetherion terrain mode): its {@code apply} binds the targets it writes, the block atlas and
     * lightmap the RenderType set, and its uniforms. Used for gbuffers programs and for the shadow pass.
     */
    public void beginPackLayer(ShaderInstance shader, Matrix4f modelView, Matrix4f projection, @Nullable float[] clipPlane) {
        packShader = shader;
        shader.setDefaultUniforms(VertexFormat.Mode.QUADS, modelView, projection, Minecraft.getInstance().getWindow());
        shader.apply();
        setClipPlane(PackPipelines.clipPlaneLocation(shader), clipPlane);
        bindMeshes();
        currentProgram = null;
    }

    /** Draws the following regions with {@code program}. */
    public void beginCompact(CompactProgram program, Matrix4f modelView, Matrix4f projection, @Nullable float[] clipPlane) {
        program.begin(modelView, projection, clipPlane);
        bindMeshes();
        currentProgram = null;
        compactProgram = program;
    }

    @Nullable
    private CompactProgram compactProgram;
    private TerrainProgram currentProgram;
    @Nullable
    private ShaderInstance packShader;

    public void drawRegion(float offsetX, float offsetY, float offsetZ, int firstCommand, int commands) {
        if (compactProgram != null) {
            GL20C.glUniform3f(compactProgram.regionOffset(), offsetX, offsetY, offsetZ);
        } else if (packShader != null) {
            // Region-local positions plus ChunkOffset are camera-relative, as vanilla's sections are.
            if (packShader.CHUNK_OFFSET != null) {
                packShader.CHUNK_OFFSET.set(offsetX, offsetY, offsetZ);
                packShader.CHUNK_OFFSET.upload();
            }
        } else {
            GL20C.glUniform3f(currentProgram.regionOffset, offsetX, offsetY, offsetZ);
        }
        Commands c = this.commands;
        boolean indirect = c.indirect != null && !DrawMethod.direct();
        DrawMethod.prepare();
        if (indirect) {
            DrawMethod.indirectDraws++;
            GL43C.glMultiDrawElementsIndirect(GL11C.GL_TRIANGLES, GL11C.GL_UNSIGNED_INT,
                    (long) firstCommand * IndirectCommandBuffer.COMMAND_BYTES, commands, 0);
        } else {
            DrawMethod.directDraws++;
            GL32C.nglMultiDrawElementsBaseVertex(GL11C.GL_TRIANGLES, c.counts + 4L * firstCommand, GL11C.GL_UNSIGNED_INT,
                    c.indexPointers + (long) Pointer.POINTER_SIZE * firstCommand, commands,
                    c.baseVertices + 4L * firstCommand);
        }
        DrawMethod.check(indirect);
    }

    /** Restores the state vanilla expects: no VAO, no program, and ShaderInstance's program cache reset. */
    public void endLayer() {
        if (commands.indirect != null) {
            GL15C.glBindBuffer(GL40C.GL_DRAW_INDIRECT_BUFFER, 0);
        }
        VertexBuffer.unbind();
        if (compactProgram != null) {
            compactProgram.end();
            compactProgram = null;
        }
        if (packShader != null) {
            packShader.clear(); // also rebinds vanilla's framebuffer
            packShader = null;
        }
        ShaderInstance shader = RenderSystem.getShader();
        if (shader != null) {
            shader.clear(); // binds program 0 and resets the cached program id, like vanilla after terrain
        } else {
            GL20C.glUseProgram(0);
        }
        currentProgram = null;
    }

    @Override
    public void close() {
        for (TerrainProgram program : programs) {
            if (program != null) {
                program.close();
            }
        }
        GL30C.glDeleteVertexArrays(vertexArray);
        arena.close();
        indices.close();
        mainCommands.close();
        shadowCommands.close();
        if (ring != null) {
            ring.close();
        }
        if (sync != null) {
            sync.close();
        }
    }
}
