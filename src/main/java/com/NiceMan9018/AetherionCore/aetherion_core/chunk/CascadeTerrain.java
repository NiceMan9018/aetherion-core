package com.NiceMan9018.AetherionCore.aetherion_core.chunk;

import com.NiceMan9018.AetherionCore.aetherion_core.chunk.graph.RenderRegion;
import com.NiceMan9018.AetherionCore.aetherion_core.chunk.graph.RenderSection;
import com.NiceMan9018.AetherionCore.aetherion_core.gpu.draw.TerrainGpu;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import net.minecraft.core.Direction;
import net.minecraft.world.phys.Vec3;
import org.joml.FrustumIntersection;
import org.joml.Matrix4f;
import org.joml.Vector3f;

/** Picks and draws the terrain of one shadow cascade. Render thread; keeps its lists between calls. */
final class CascadeTerrain {
    private static final int SOLID = 1 << TerrainLayer.SOLID.ordinal();
    private static final int CUTOUT = 1 << TerrainLayer.CUTOUT_MIPPED.ordinal() | 1 << TerrainLayer.CUTOUT.ordinal();

    private final ObjectArrayList<RenderRegion> regions = new ObjectArrayList<>();
    /** Per region: first solid command, first cutout command, the end. */
    private final IntArrayList ranges = new IntArrayList();
    private final ObjectArrayList<RenderSection> picked = new ObjectArrayList<>();
    final ObjectArrayList<RenderSection> blockEntitySections = new ObjectArrayList<>();
    /** What can cast a shadow into the picture; only for a map drawn every frame, as it changes with every turn. */
    final ShadowViewCull view = new ShadowViewCull();

    private boolean mayBeSeen(Vec3 camera, int x, int y, int z, int sizeX, int sizeY, int sizeZ) {
        float minX = (float) (x - camera.x) - 1.0F;
        float minY = (float) (y - camera.y) - 1.0F;
        float minZ = (float) (z - camera.z) - 1.0F;
        return view.mayShadowView(minX, minY, minZ, minX + sizeX + 2, minY + sizeY + 2, minZ + sizeZ + 2);
    }

    int draw(TerrainGpu gpu, ObjectArrayList<RenderRegion> reachable, Vec3 camera, FrustumIntersection sides, Vector3f toLight,
             Matrix4f modelView, Matrix4f projection, TerrainGpu.CompactProgram solid, TerrainGpu.CompactProgram cutout) {
        int sections = 0;
        regions.clear();
        ranges.clear();
        blockEntitySections.clear();
        gpu.selectCommands(true);
        try {
            gpu.resetCommands();
            int faces = facing(toLight);
            for (int r = 0, n = reachable.size(); r < n; r++) {
                RenderRegion region = reachable.get(r);
                if (!inside(sides, camera, region.originX(), region.originY(), region.originZ(), 128, 64, 128)
                        || !mayBeSeen(camera, region.originX(), region.originY(), region.originZ(), 128, 64, 128)) {
                    continue;
                }
                picked.clear();
                ObjectArrayList<RenderSection> list = region.reachable;
                for (int i = 0, m = list.size(); i < m; i++) {
                    RenderSection section = list.get(i);
                    boolean geometry = (section.layerMask & (SOLID | CUTOUT)) != 0;
                    if (section.removed || !geometry && section.blockEntities.isEmpty()
                            || !inside(sides, camera, section.originX(), section.originY(), section.originZ(), 16, 16, 16)
                            || !mayBeSeen(camera, section.originX(), section.originY(), section.originZ(), 16, 16, 16)) {
                        continue;
                    }
                    if (geometry) {
                        picked.add(section);
                    }
                    if (!section.blockEntities.isEmpty()) {
                        blockEntitySections.add(section);
                    }
                }
                if (picked.isEmpty()) {
                    continue;
                }
                sections += picked.size();
                regions.add(region);
                ranges.add(gpu.commandCount());
                add(gpu, SOLID, faces);
                ranges.add(gpu.commandCount());
                add(gpu, CUTOUT, faces);
            }
            ranges.add(gpu.commandCount());
            gpu.finishCommands();
            drawPart(gpu, 0, camera, solid, modelView, projection);
            drawPart(gpu, 1, camera, cutout, modelView, projection);
        } finally {
            gpu.selectCommands(false);
        }
        return sections;
    }

    /** Model faces may reach a block out of their section. */
    private static boolean inside(FrustumIntersection sides, Vec3 camera, int x, int y, int z, int sizeX, int sizeY, int sizeZ) {
        float minX = (float) (x - camera.x) - 1.0F;
        float minY = (float) (y - camera.y) - 1.0F;
        float minZ = (float) (z - camera.z) - 1.0F;
        return sides.testAab(minX, minY, minZ, minX + sizeX + 2, minY + sizeY + 2, minZ + sizeZ + 2);
    }

    /** Bit per face group that can be lit, and the one of quads that face no single direction. */
    private static int facing(Vector3f toLight) {
        int groups = 1 << FaceGroups.UNASSIGNED;
        for (Direction direction : Direction.values()) {
            if (direction.getStepX() * toLight.x + direction.getStepY() * toLight.y + direction.getStepZ() * toLight.z > 0.0F) {
                groups |= 1 << FaceGroups.of(direction);
            }
        }
        return groups;
    }

    /** The picked sections' quads in these layers; runs that follow each other in the buffer are one command. */
    private void add(TerrainGpu gpu, int layers, int faces) {
        for (int i = 0, n = picked.size(); i < n; i++) {
            RenderSection section = picked.get(i);
            for (int layer = 0; layer < TerrainLayer.COUNT; layer++) {
                if ((section.layerMask & layers & 1 << layer) == 0) {
                    continue;
                }
                int base = layer * FaceGroups.COUNT;
                int first = 0;
                int quads = 0;
                for (int group = 0; group < FaceGroups.COUNT; group++) {
                    int count = (faces & 1 << group) == 0 ? 0 : section.groupQuads[base + group];
                    if (count == 0) {
                        continue;
                    }
                    int start = section.allocOffset + section.groupStart[base + group];
                    if (quads > 0 && first + quads * 4 == start) {
                        quads += count;
                        continue;
                    }
                    if (quads > 0) {
                        gpu.addCommand(quads, first);
                    }
                    first = start;
                    quads = count;
                }
                if (quads > 0) {
                    gpu.addCommand(quads, first);
                }
            }
        }
    }

    private void drawPart(TerrainGpu gpu, int part, Vec3 camera, TerrainGpu.CompactProgram program, Matrix4f modelView, Matrix4f projection) {
        gpu.beginCompact(program, modelView, projection, null);
        for (int r = 0, n = regions.size(); r < n; r++) {
            int first = ranges.getInt(r * 2 + part);
            int count = ranges.getInt(r * 2 + part + 1) - first;
            if (count > 0) {
                RenderRegion region = regions.get(r);
                gpu.drawRegion((float) (region.originX() - camera.x), (float) (region.originY() - camera.y),
                        (float) (region.originZ() - camera.z), first, count);
            }
        }
        gpu.endLayer();
    }
}
