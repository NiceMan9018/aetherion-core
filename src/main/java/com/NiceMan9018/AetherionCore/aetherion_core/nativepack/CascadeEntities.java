package com.NiceMan9018.AetherionCore.aetherion_core.nativepack;

import com.NiceMan9018.AetherionCore.aetherion_core.chunk.TerrainRenderer;
import com.NiceMan9018.AetherionCore.aetherion_core.chunk.graph.RenderSection;
import com.NiceMan9018.AetherionCore.aetherion_core.shader.pipeline.GroupedBuffers;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexSorting;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Matrix4fStack;

/**
 * Mobs, items, the player, chests and signs in a shadow map: the game's own renderers draw them from the light's
 * side, with one buffer per texture, so each texture is one draw.
 */
final class CascadeEntities implements AutoCloseable {
    private final GroupedBuffers grouped = new GroupedBuffers();
    private final ByteBufferBuilder shared = new ByteBufferBuilder(64 * 1024);
    private final MultiBufferSource.BufferSource source = MultiBufferSource.immediateWithBuffers(grouped, shared);
    private final PoseStack pose = new PoseStack();

    /** @param casters the map's projection, reaching further towards the light */
    void draw(Matrix4f view, Matrix4f projection, Matrix4f casters, Vec3 camera, float partialTick, TerrainRenderer terrain) {
        List<RenderSection> sections = terrain.cascadeBlockEntities();
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.level == null) {
            return;
        }
        Matrix4f savedProjection = new Matrix4f(RenderSystem.getProjectionMatrix());
        VertexSorting savedSorting = RenderSystem.getVertexSorting();
        Matrix4fStack modelView = RenderSystem.getModelViewStack();
        modelView.pushMatrix();
        modelView.set(view);
        RenderSystem.applyModelViewMatrix();
        RenderSystem.setProjectionMatrix(new Matrix4f(projection), VertexSorting.ORTHOGRAPHIC_Z);
        var dispatcher = minecraft.getEntityRenderDispatcher();
        boolean hitboxes = dispatcher.shouldRenderHitBoxes();
        dispatcher.setRenderShadow(false);
        dispatcher.setRenderHitBoxes(false);
        try {
            Frustum frustum = new Frustum(view, casters) {
                @Override
                public boolean isVisible(AABB box) {
                    return super.isVisible(box) && terrain.mayShadowCascade(
                            (float) (box.minX - camera.x), (float) (box.minY - camera.y), (float) (box.minZ - camera.z),
                            (float) (box.maxX - camera.x), (float) (box.maxY - camera.y), (float) (box.maxZ - camera.z));
                }
            };
            frustum.prepare(camera.x, camera.y, camera.z);
            Entity viewer = minecraft.getCameraEntity();
            for (Entity entity : minecraft.level.entitiesForRendering()) {
                if (entity.isSpectator() || entity != viewer && !dispatcher.shouldRender(entity, frustum, camera.x, camera.y, camera.z)) {
                    continue;
                }
                dispatcher.render(entity, Mth.lerp(partialTick, entity.xOld, entity.getX()) - camera.x,
                        Mth.lerp(partialTick, entity.yOld, entity.getY()) - camera.y,
                        Mth.lerp(partialTick, entity.zOld, entity.getZ()) - camera.z, entity.getViewYRot(partialTick), partialTick,
                        pose, source, dispatcher.getPackedLightCoords(entity, partialTick));
            }
            var blockEntities = minecraft.getBlockEntityRenderDispatcher();
            for (int i = 0, n = sections.size(); i < n; i++) {
                for (BlockEntity blockEntity : sections.get(i).blockEntities) {
                    BlockPos pos = blockEntity.getBlockPos();
                    if (!frustum.isVisible(new AABB(pos).inflate(1.0))) {
                        continue;
                    }
                    pose.pushPose();
                    pose.translate(pos.getX() - camera.x, pos.getY() - camera.y, pos.getZ() - camera.z);
                    blockEntities.render(blockEntity, partialTick, pose, source);
                    pose.popPose();
                }
            }
            source.endBatch();
            grouped.endFrame();
        } finally {
            dispatcher.setRenderShadow(minecraft.options.entityShadows().get());
            dispatcher.setRenderHitBoxes(hitboxes);
            modelView.popMatrix();
            RenderSystem.applyModelViewMatrix();
            RenderSystem.setProjectionMatrix(savedProjection, savedSorting);
        }
    }

    @Override
    public void close() {
        grouped.closeAll();
        shared.close();
    }
}
