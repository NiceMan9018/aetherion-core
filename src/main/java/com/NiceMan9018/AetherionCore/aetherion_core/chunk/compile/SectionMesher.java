package com.NiceMan9018.AetherionCore.aetherion_core.chunk.compile;

import com.NiceMan9018.AetherionCore.aetherion_core.chunk.FaceGroups;
import com.NiceMan9018.AetherionCore.aetherion_core.chunk.TerrainLayer;
import com.NiceMan9018.AetherionCore.aetherion_core.chunk.graph.RenderSection;
import com.NiceMan9018.AetherionCore.aetherion_core.chunk.result.MeshResult;
import com.NiceMan9018.AetherionCore.aetherion_core.sight.SightGrid;
import com.NiceMan9018.AetherionCore.aetherion_core.gpu.vertex.TerrainFormat;
import com.NiceMan9018.AetherionCore.aetherion_core.material.MaterialTable;
import com.NiceMan9018.AetherionCore.aetherion_core.mixin.accessor.WeightedBakedModelAccessor;
import com.mojang.blaze3d.vertex.PoseStack;
import it.unimi.dsi.fastutil.longs.LongSet;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.ItemBlockRenderTypes;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.block.BlockRenderDispatcher;
import net.minecraft.client.renderer.block.ModelBlockRenderer;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderDispatcher;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.client.renderer.chunk.RenderChunkRegion;
import net.minecraft.client.renderer.chunk.VisGraph;
import net.minecraft.client.renderer.chunk.VisibilitySet;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.client.resources.model.SimpleBakedModel;
import net.minecraft.client.resources.model.WeightedBakedModel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.Portal;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.Fluid;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.level.material.Fluids;
import net.neoforged.neoforge.client.ClientHooks;
import net.neoforged.neoforge.client.model.data.ModelData;
import org.lwjgl.system.MemoryUtil;

/**
 * Meshes one section on a worker thread. One instance per worker.
 *
 * <p>Blocks are fed through vanilla's own {@link BlockRenderDispatcher} with NeoForge's ModelData and
 * per-model render types, exactly as vanilla's section compiler does, so modded baked models (Create,
 * connected textures, ...) and the {@code AddSectionGeometryEvent} keep working. Hidden-face culling
 * comes from that path too: with {@code checkSides} on, faces against an occluding neighbour
 * ({@code Block.shouldRenderFace}) and fluid faces against the same fluid never reach the sink.
 */
final class SectionMesher {
    private static final Direction[] DIRECTIONS = Direction.values();

    private final TerrainVertexSink[] sinks = new TerrainVertexSink[TerrainLayer.COUNT];
    private final PoseStack pose = new PoseStack();
    private final RandomSource random = RandomSource.create();
    private final BlockPos.MutableBlockPos cursor = new BlockPos.MutableBlockPos();
    private final BlockPos.MutableBlockPos neighbor = new BlockPos.MutableBlockPos();
    private final BlockRenderDispatcher blocks;
    private final BlockEntityRenderDispatcher blockEntities;
    private long[] sortKeys = new long[1024];
    /**
     * The section's blocks and those around it, read once each: a block is asked for by itself and by up to six
     * neighbours, and mods can make {@code canOcclude} costly (22 % of all meshing in ATM10, 2026-12-26).
     */
    private static final int CELLS = 18;
    private final SectionCells answers = new SectionCells();
    private final BlockState[] states = answers.states;
    /** Per cell: 0 not asked yet, else {@link #FULL_CUBE} or {@link #NOT_FULL}. */
    private final byte[] cubes = new byte[CELLS * CELLS * CELLS];
    private static final byte FULL_CUBE = 1;
    private static final byte NOT_FULL = 2;
    /** Models that draw nothing once all six sides are hidden. Weak: a resource reload brings new ones. */
    private final Map<BakedModel, Boolean> sidesOnly = new WeakHashMap<>();
    /** The section is meshed for a shader pack. */
    private boolean extended;

    SectionMesher() {
        Minecraft minecraft = Minecraft.getInstance();
        this.blocks = minecraft.getBlockRenderer();
        this.blockEntities = minecraft.getBlockEntityRenderDispatcher();
        for (TerrainLayer layer : TerrainLayer.VALUES) {
            sinks[layer.ordinal()] = new TerrainVertexSink(layer.sorted);
        }
    }

    /** The full opaque blocks of the section at work; null until there is one. */
    private long[] opaque;

    MeshResult mesh(BuildTask task) {
        RenderSection section = task.section();
        RenderChunkRegion region = task.region();
        float localX = (section.x & (TerrainFormat.REGION_WIDTH_SECTIONS - 1)) * 16;
        float localY = (section.y & (TerrainFormat.REGION_HEIGHT_SECTIONS - 1)) * 16;
        float localZ = (section.z & (TerrainFormat.REGION_WIDTH_SECTIONS - 1)) * 16;
        extended = task.target().extendedVertices();
        for (TerrainVertexSink sink : sinks) {
            sink.begin(localX, localY, localZ, extended);
        }

        List<BlockEntity> local = new ArrayList<>();
        List<BlockEntity> global = new ArrayList<>();
        VisGraph visGraph = new VisGraph();
        opaque = null;
        int minX = section.originX();
        int minY = section.originY();
        int minZ = section.originZ();

        answers.begin(minX, minY, minZ);
        ((SectionCells.Holder) region).aetherion$setCells(answers);
        Arrays.fill(cubes, (byte) 0);
        LongSet hidden = task.target().hiddenBlocks();
        ModelBlockRenderer.enableCaching();
        try {
            for (int y = 0; y < 16; y++) {
                for (int z = 0; z < 16; z++) {
                    for (int x = 0; x < 16; x++) {
                        cursor.set(minX + x, minY + y, minZ + z);
                        BlockState state = state(region, cursor, cell(x, y, z));
                        if (state.isAir() || !hidden.isEmpty() && state.getBlock() instanceof Portal && hidden.contains(cursor.asLong())) {
                            continue;
                        }
                        meshBlock(region, state, cursor, x, y, z, visGraph, local, global);
                    }
                }
            }
            for (TerrainVertexSink sink : sinks) {
                sink.clearBlock();
            }
            ClientHooks.addAdditionalGeometry(task.additionalRenderers(), this::sinkFor, region, pose);
        } finally {
            ModelBlockRenderer.clearCache();
            ((SectionCells.Holder) region).aetherion$setCells(null);
        }

        MeshResult result = new MeshResult(section, task.version());
        result.visibility = encode(visGraph.resolve());
        result.opaque = opaque;
        opaque = null;
        result.blockEntities = local.isEmpty() ? List.of() : local;
        result.globalBlockEntities = global.isEmpty() ? List.of() : global;
        assemble(result, task);
        return result;
    }

    private void meshBlock(RenderChunkRegion region, BlockState state, BlockPos pos, int x, int y, int z,
                           VisGraph visGraph, List<BlockEntity> local, List<BlockEntity> global) {
        boolean solid = state.isSolidRender(region, pos);
        if (solid) {
            visGraph.setOpaque(pos);
            if (opaque == null) {
                opaque = new long[64];
            }
            SightGrid.setOpaque(opaque, x, y, z);
        }
        if (state.hasBlockEntity()) {
            BlockEntity blockEntity = region.getBlockEntity(pos);
            if (blockEntity != null) {
                addBlockEntity(blockEntity, local, global);
            }
        }
        FluidState fluid = state.getFluidState();
        int emission = state.getLightEmission(region, pos);
        if (!fluid.isEmpty() && !insideFluid(region, fluid, pos, cell(x, y, z))) {
            TerrainVertexSink sink = sinkFor(ItemBlockRenderTypes.getRenderLayer(fluid));
            sink.setMaterial(MaterialTable.idOf(fluid.createLegacyBlock()));
            sink.setBlock(x, y, z, emission, true);
            blocks.renderLiquid(pos, region, sink, state, fluid);
            sink.flush();
        }
        if (state.getRenderShape() == RenderShape.MODEL) {
            BakedModel model = blocks.getBlockModel(state);
            boolean buried = solid && buried(region, pos, cell(x, y, z));
            if (buried && sidesOnly(model)) {
                return;
            }
            ModelData data = model.getModelData(region, pos, state, region.getModelData(pos));
            int material = MaterialTable.idOf(state);
            int layerOverride = MaterialTable.layerOf(state); // a shader pack's layer.* (4b.5c)
            random.setSeed(state.getSeed(pos));
            var types = model.getRenderTypes(state, random, data);
            // Models drawn in several layers rely on their order, and an override is the pack's own choice.
            boolean oneLayer = layerOverride < 0 && types.asList().size() == 1;
            for (RenderType type : types) {
                if (buried) {
                    random.setSeed(state.getSeed(pos));
                    if (model.getQuads(state, null, random, data, type).isEmpty()) {
                        continue; // nothing but faces against full opaque cubes: all would be left out one by one
                    }
                }
                TerrainVertexSink sink = layerOverride >= 0 ? sinks[layerOverride] : sinkFor(type);
                sink.setMaterial(material);
                sink.setBlock(x, y, z, emission, false);
                boolean toSolid = oneLayer && canTurnSolid(type);
                if (toSolid) {
                    TerrainVertexSink opaque = sinks[TerrainLayer.SOLID.ordinal()];
                    opaque.setMaterial(material);
                    opaque.setBlock(x, y, z, emission, false);
                    sink.setOpaqueSink(opaque);
                }
                pose.last().pose().translation(x, y, z); // set, not pushed: a push allocates two matrices per block
                blocks.renderBatched(state, pos, region, pose, sink, true, random, data, type);
                pose.setIdentity();
                sink.flush();
                sink.setOpaqueSink(null);
            }
        }
    }

    /** Index into {@link #states}; section-relative coordinates from -1 to 16. */
    private static int cell(int x, int y, int z) {
        return ((y + 1) * CELLS + z + 1) * CELLS + x + 1;
    }

    private static int beside(int cell, Direction direction) {
        return cell + (direction.getStepY() * CELLS + direction.getStepZ()) * CELLS + direction.getStepX();
    }

    private BlockState state(RenderChunkRegion region, BlockPos pos, int cell) {
        BlockState state = states[cell];
        if (state == null) {
            states[cell] = state = region.getBlockState(pos);
        }
        return state;
    }

    private boolean fullCube(RenderChunkRegion region, BlockPos pos, int cell) {
        byte known = cubes[cell];
        if (known == 0) {
            BlockState state = state(region, pos, cell);
            cubes[cell] = known = state.canOcclude() && state.isSolidRender(region, pos) ? FULL_CUBE : NOT_FULL;
        }
        return known == FULL_CUBE;
    }

    /** A full opaque cube with one on every side. */
    private boolean buried(RenderChunkRegion region, BlockPos pos, int cell) {
        if (!fullCube(region, pos, cell)) {
            return false;
        }
        for (Direction direction : DIRECTIONS) {
            if (!fullCube(region, neighbor.setWithOffset(pos, direction), beside(cell, direction))) {
                return false;
            }
        }
        return true;
    }

    /**
     * Water or lava whose every side is hidden by what is next to it, by the same question vanilla asks: it would
     * draw nothing, but only after working out its blended biome colour (18 % of all meshing in flight over an
     * ocean, 2026-12-26). Other mods' fluids may draw themselves, so they are always asked.
     */
    private boolean insideFluid(RenderChunkRegion region, FluidState fluid, BlockPos pos, int cell) {
        Fluid type = fluid.getType();
        if (type != Fluids.WATER && type != Fluids.FLOWING_WATER && type != Fluids.LAVA && type != Fluids.FLOWING_LAVA) {
            return false;
        }
        for (Direction direction : DIRECTIONS) {
            BlockState beside = state(region, neighbor.setWithOffset(pos, direction), beside(cell, direction));
            if (!beside.shouldHideAdjacentFluidFace(direction.getOpposite(), fluid)) {
                return false;
            }
        }
        return true;
    }

    /** Only the game's own two model classes: any other may add quads of its own to what a list holds. */
    private boolean sidesOnly(BakedModel model) {
        if (model.getClass() != SimpleBakedModel.class && model.getClass() != WeightedBakedModel.class) {
            return false;
        }
        Boolean known = sidesOnly.get(model);
        if (known == null) {
            if (model.getClass() == SimpleBakedModel.class) {
                known = model.getQuads(null, null, random).isEmpty();
            } else {
                known = true;
                for (var entry : ((WeightedBakedModelAccessor) model).aetherion$models()) {
                    known &= entry.data().getClass() == SimpleBakedModel.class && entry.data().getQuads(null, null, random).isEmpty();
                }
            }
            sidesOnly.put(model, known);
        }
        return known;
    }

    private <E extends BlockEntity> void addBlockEntity(E blockEntity, List<BlockEntity> local, List<BlockEntity> global) {
        BlockEntityRenderer<E> renderer = blockEntities.getRenderer(blockEntity);
        if (renderer != null) {
            (renderer.shouldRenderOffScreen(blockEntity) ? global : local).add(blockEntity);
        }
    }

    /** Without a pack the cutout layer is sampled without mipmaps, which the solid layer would change. */
    private boolean canTurnSolid(RenderType type) {
        return type == RenderType.cutoutMipped() || type == RenderType.cutout() && extended;
    }

    private TerrainVertexSink sinkFor(RenderType type) {
        TerrainLayer layer = TerrainLayer.of(type);
        return sinks[(layer == null ? TerrainLayer.CUTOUT : layer).ordinal()];
    }

    /** Packs every sink into one native buffer: layer by layer, face group by face group. */
    private void assemble(MeshResult result, BuildTask task) {
        for (TerrainVertexSink sink : sinks) {
            sink.flush();
        }
        long total = 0;
        for (TerrainVertexSink sink : sinks) {
            total += sink.bytes();
        }
        if (total == 0) {
            return;
        }
        int stride = sinks[0].stride();
        int quadBytes = stride * 4;
        long out = MemoryUtil.nmemAlloc(total);
        long cursorBytes = 0;
        int largest = 0;
        for (TerrainLayer layer : TerrainLayer.VALUES) {
            TerrainVertexSink sink = sinks[layer.ordinal()];
            for (int group = 0; group < FaceGroups.COUNT; group++) {
                NativeBuffer buffer = sink.groups[group];
                int slot = layer.ordinal() * FaceGroups.COUNT + group;
                int quads = (int) (buffer.position / quadBytes);
                result.groupStart[slot] = (int) (cursorBytes / stride);
                result.groupQuads[slot] = quads;
                largest = Math.max(largest, quads);
                if (quads == 0) {
                    continue;
                }
                if (layer.sorted) {
                    keepForResort(result, sink, buffer, quads, task);
                    sortQuads(buffer.address, sink.centroids.elements(), quads, out + cursorBytes,
                            localCamera(task.cameraX(), result.section.region.originX()),
                            localCamera(task.cameraY(), result.section.region.originY()),
                            localCamera(task.cameraZ(), result.section.region.originZ()), quadBytes);
                } else {
                    MemoryUtil.memCopy(buffer.address, out + cursorBytes, buffer.position);
                }
                cursorBytes += buffer.position;
            }
        }
        result.data = out;
        result.vertexCount = (int) (total / stride);
        result.largestGroupQuads = largest;
    }

    private static float localCamera(double camera, int regionOrigin) {
        return (float) (camera - regionOrigin);
    }

    private static void keepForResort(MeshResult result, TerrainVertexSink sink, NativeBuffer buffer, int quads, BuildTask task) {
        result.translucentData = MemoryUtil.nmemAlloc(buffer.position);
        MemoryUtil.memCopy(buffer.address, result.translucentData, buffer.position);
        result.translucentQuads = quads;
        result.translucentCentroids = Arrays.copyOf(sink.centroids.elements(), quads * 3);
        result.sortX = task.cameraX();
        result.sortY = task.cameraY();
        result.sortZ = task.cameraZ();
    }

    /** Writes the quads at {@code src} to {@code dst}, farthest from the camera first. */
    private void sortQuads(long src, float[] centroids, int quads, long dst, float cx, float cy, float cz, int quadBytes) {
        if (sortKeys.length < quads) {
            sortKeys = new long[Math.max(quads, sortKeys.length * 2)];
        }
        TranslucentOrder.sort(src, centroids, quads, dst, cx, cy, cz, sortKeys, quadBytes);
    }

    private static long encode(VisibilitySet set) {
        long bits = 0L;
        for (Direction from : DIRECTIONS) {
            for (Direction to : DIRECTIONS) {
                if (set.visibilityBetween(from, to)) {
                    bits |= 1L << (from.ordinal() * 6 + to.ordinal());
                }
            }
        }
        return bits;
    }

    void free() {
        for (TerrainVertexSink sink : sinks) {
            sink.free();
        }
    }
}
