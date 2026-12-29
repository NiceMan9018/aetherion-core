package com.NiceMan9018.AetherionCore.aetherion_core.shader.pipeline;

import com.NiceMan9018.AetherionCore.aetherion_core.chunk.TerrainRenderer;
import com.NiceMan9018.AetherionCore.aetherion_core.chunk.graph.RenderSection;
import com.NiceMan9018.AetherionCore.aetherion_core.material.PackIds;
import com.NiceMan9018.AetherionCore.aetherion_core.shader.geometry.DrawIds;
import com.NiceMan9018.AetherionCore.aetherion_core.shader.target.ShadowSettings;
import com.NiceMan9018.AetherionCore.aetherion_core.shader.uniform.UniformValues;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexSorting;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.client.renderer.entity.EntityRenderDispatcher;
import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Matrix4fStack;

/**
 * Entities in the shadow pass (Phase 4c.1): {@code shadowEntities} draws every entity within the
 * shadow distance, {@code shadowPlayer} only the camera's entity (drawn in first person too, as
 * the packs that ask for it expect). Vanilla's renderers draw them from the shadow camera, and
 * while {@link PackPipeline#inShadowPass} is set every shader they ask for is the pack's
 * shadow program for it ({@code shadow_entities}, {@code shadow_block}, ... or {@code shadow}). Each entity's {@code entityId} is recorded per
 * vertex (Phase 7.3; one flush per entity before), so all of them share the batches, and each render
 * type has its own buffer (Phase 9.1), so it is one draw for all entities. {@code shadowBlockEntities}
 * draws the block entities of the sections the shadow pass reaches the same way (B13). Render thread.
 */
final class ShadowEntities implements AutoCloseable {
    private final ByteBufferBuilder buffer = new ByteBufferBuilder(256 * 1024);
    /**
     * Vanilla's layout: one shared buffer, plus fixed buffers for the glint types as vanilla's own
     * buffer source has, so an enchanted item can ask for its glint while it is being written.
     */
    private final java.util.SequencedMap<net.minecraft.client.renderer.RenderType, ByteBufferBuilder> glints = glintBuffers();
    private final MultiBufferSource.BufferSource source = MultiBufferSource.immediateWithBuffers(glints, buffer);
    /** Phase 9.1: a buffer per render type, so each type is one draw for all entities. */
    private final GroupedBuffers grouped = new GroupedBuffers();
    private final MultiBufferSource.BufferSource groupedSource = MultiBufferSource.immediateWithBuffers(grouped, buffer);
    /** Self-test and benchmark switch: false = vanilla's shared buffer (a draw per change of render type). */
    static volatile boolean groupByType = true;
    /** Draws the last {@link #draw} issued (self-test, benchmark). */
    static volatile int lastDraws;
    /** Block entities the last {@link #draw} drew (self-test). */
    static volatile int lastBlockEntities;
    private final PoseStack pose = new PoseStack();
    private final List<Entity> drawn = new ArrayList<>();

    private static java.util.SequencedMap<net.minecraft.client.renderer.RenderType, ByteBufferBuilder> glintBuffers() {
        java.util.SequencedMap<net.minecraft.client.renderer.RenderType, ByteBufferBuilder> fixed = new java.util.LinkedHashMap<>();
        for (net.minecraft.client.renderer.RenderType type : List.of(net.minecraft.client.renderer.RenderType.armorEntityGlint(),
                net.minecraft.client.renderer.RenderType.glint(), net.minecraft.client.renderer.RenderType.glintTranslucent(),
                net.minecraft.client.renderer.RenderType.entityGlint(), net.minecraft.client.renderer.RenderType.entityGlintDirect())) {
            fixed.put(type, new ByteBufferBuilder(type.bufferSize()));
        }
        return fixed;
    }

    /** @return the number of entities drawn */
    int draw(PackPipeline pipeline, ShadowSettings settings, Vec3 camera, float partialTick,
             TerrainRenderer terrain) {
        List<RenderSection> blockEntitySections = terrain.shadowBlockEntitySections();
        lastBlockEntities = 0;
        Minecraft minecraft = Minecraft.getInstance();
        ClientLevel level = minecraft.level;
        Entity viewer = PackPipelines.drawingFar() ? null : minecraft.getCameraEntity(); // not in that world
        boolean blockEntities = (settings.blockEntities || settings.lightBlockEntities) && !blockEntitySections.isEmpty();
        if (level == null || !(settings.entities || settings.player && viewer != null || blockEntities)) {
            return 0;
        }
        // IP.4: the pack's distance limit, shortened for entities by entityShadowDistanceMul.
        float mul = settings.entityDistanceMul;
        double max = pipeline.shadowDistances(settings, mul != 1.0F && mul >= 0.0F
                ? settings.distanceRenderMul * mul : settings.distanceRenderMul).max();
        drawn.clear();
        UniformValues values = pipeline.frame;
        EntityRenderDispatcher dispatcher = minecraft.getEntityRenderDispatcher();
        if (settings.entities) {
            // 5.3: the same test vanilla gives the main view (the entity type's render distance, then the
            // frustum), against the shadow camera's: entities outside the shadow map cost no renderer work,
            // nor do those whose shadow cannot fall into the view (as Iris).
            Frustum shadowFrustum = new CasterFrustum(values.shadowModelView, values.shadowProjection, camera, terrain);
            shadowFrustum.prepare(camera.x, camera.y, camera.z);
            double range = pipeline.frame.shadowDistance;
            for (Entity entity : level.entitiesForRendering()) {
                if (entity == viewer ? settings.player || settings.entities
                        : Math.abs(entity.getX() - camera.x) <= range && Math.abs(entity.getZ() - camera.z) <= range
                        && withinBox(entity, camera, max)
                        && dispatcher.shouldRender(entity, shadowFrustum, camera.x, camera.y, camera.z)) {
                    drawn.add(entity);
                }
            }
        } else if (settings.player && viewer != null) {
            drawn.add(viewer);
        }

        Matrix4f savedProjection = new Matrix4f(RenderSystem.getProjectionMatrix());
        VertexSorting savedSorting = RenderSystem.getVertexSorting();
        Matrix4fStack modelView = RenderSystem.getModelViewStack();
        modelView.pushMatrix();
        modelView.set(values.shadowModelView);
        RenderSystem.applyModelViewMatrix();
        RenderSystem.setProjectionMatrix(new Matrix4f(values.shadowProjection), VertexSorting.ORTHOGRAPHIC_Z);
        dispatcher.setRenderShadow(false); // vanilla's blob shadows are not shadow casters
        boolean hitboxes = dispatcher.shouldRenderHitBoxes();
        dispatcher.setRenderHitBoxes(false);
        pipeline.inShadowPass = true;
        boolean wasRouting = PackPipelines.routing;
        PackPipelines.routing = true; // the shadow pass runs guarded, with routing off
        try {
            boolean group = groupByType;
            MultiBufferSource.BufferSource source = group ? groupedSource : this.source;
            long drawsBefore = com.NiceMan9018.AetherionCore.aetherion_core.debug.FrameCounters.vanillaDraws;
            for (Entity entity : drawn) {
                // Phase 7.3: recorded per vertex, so all entities share the batches.
                com.NiceMan9018.AetherionCore.aetherion_core.shader.geometry.DrawIds.setEntity(PackIds.entity(entity), 0);
                double x = Mth.lerp(partialTick, entity.xOld, entity.getX()) - camera.x;
                double y = Mth.lerp(partialTick, entity.yOld, entity.getY()) - camera.y;
                double z = Mth.lerp(partialTick, entity.zOld, entity.getZ()) - camera.z;
                float yaw = entity.getViewYRot(partialTick);
                dispatcher.render(entity, x, y, z, yaw, partialTick, pose, source,
                        dispatcher.getPackedLightCoords(entity, partialTick));
            }
            com.NiceMan9018.AetherionCore.aetherion_core.shader.geometry.DrawIds.setEntity(DrawIds.NONE, 0);
            if (blockEntities) {
                if (pipeline.separateShadowBlockEntities()) {
                    source.endBatch(); // IP.5: the pack's shadow_block; else both share the batches
                    pipeline.shadowBlockEntities = true;
                }
                lastBlockEntities = drawBlockEntities(settings, blockEntitySections, camera, max, partialTick, source);
            }
            source.endBatch();
            if (group) {
                grouped.endFrame();
            }
            lastDraws = (int) (com.NiceMan9018.AetherionCore.aetherion_core.debug.FrameCounters.vanillaDraws - drawsBefore);
        } finally {
            pipeline.inShadowPass = false;
            pipeline.shadowBlockEntities = false;
            PackPipelines.routing = wasRouting;
            DrawIds.setEntity(DrawIds.NONE, 0);
            DrawIds.setBlockEntity(DrawIds.NONE);
            dispatcher.setRenderShadow(minecraft.options.entityShadows().get());
            dispatcher.setRenderHitBoxes(hitboxes);
            modelView.popMatrix();
            RenderSystem.applyModelViewMatrix();
            RenderSystem.setProjectionMatrix(savedProjection, savedSorting);
        }
        return drawn.size();
    }

    private int drawBlockEntities(ShadowSettings settings, List<RenderSection> sections, Vec3 camera, double max,
                                  float partialTick, MultiBufferSource source) {
        var dispatcher = Minecraft.getInstance().getBlockEntityRenderDispatcher();
        int count = 0;
        for (int i = 0, n = sections.size(); i < n; i++) {
            for (BlockEntity blockEntity : sections.get(i).blockEntities) {
                BlockPos pos = blockEntity.getBlockPos();
                double x = pos.getX() - camera.x;
                double y = pos.getY() - camera.y;
                double z = pos.getZ() - camera.z;
                if (!settings.blockEntities && blockEntity.getBlockState().getLightEmission() == 0
                        || x + 1 < -max || x - 1 > max || y + 1 < -max || y - 1 > max || z + 1 < -max || z - 1 > max) {
                    continue;
                }
                DrawIds.setBlockEntity(PackIds.blockEntity(blockEntity.getBlockState()));
                pose.pushPose();
                pose.translate(x, y, z);
                dispatcher.render(blockEntity, partialTick, pose, source); // tests its own view distance
                pose.popPose();
                count++;
            }
        }
        DrawIds.setBlockEntity(DrawIds.NONE);
        return count;
    }

    /**
     * The sides of the shadow map (not its depth, which packs squash: casters past the near plane still
     * count) and the terrain's test of what can shadow the view.
     */
    static final class CasterFrustum extends Frustum {
        private final Vec3 camera;
        private final TerrainRenderer terrain;

        CasterFrustum(Matrix4f modelView, Matrix4f projection, Vec3 camera, TerrainRenderer terrain) {
            super(modelView, sides(projection));
            this.camera = camera;
            this.terrain = terrain;
        }

        /** Depth shrunk until near and far are out of reach; not to zero, which vanilla's normalized planes turn into NaN. */
        static Matrix4f sides(Matrix4f projection) {
            return new Matrix4f().scaling(1.0F, 1.0F, 0.01F).mul(projection);
        }

        @Override
        public boolean isVisible(net.minecraft.world.phys.AABB box) {
            return super.isVisible(box) && terrain.mayShadowView(
                    (float) (box.minX - camera.x), (float) (box.minY - camera.y), (float) (box.minZ - camera.z),
                    (float) (box.maxX - camera.x), (float) (box.maxY - camera.y), (float) (box.maxZ - camera.z));
        }
    }

    private static boolean withinBox(Entity entity, Vec3 camera, double max) {
        net.minecraft.world.phys.AABB box = entity.getBoundingBoxForCulling();
        return box.maxX >= camera.x - max && box.minX <= camera.x + max && box.maxY >= camera.y - max
                && box.minY <= camera.y + max && box.maxZ >= camera.z - max && box.minZ <= camera.z + max;
    }

    @Override
    public void close() {
        grouped.closeAll();
        glints.values().forEach(ByteBufferBuilder::close);
        buffer.close();
    }
}
