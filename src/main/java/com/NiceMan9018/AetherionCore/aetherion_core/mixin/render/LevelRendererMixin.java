package com.NiceMan9018.AetherionCore.aetherion_core.mixin.render;

import com.NiceMan9018.AetherionCore.aetherion_core.shader.ParticleOrdering;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import java.util.function.Predicate;
import net.minecraft.client.particle.ParticleEngine;
import net.minecraft.client.particle.ParticleRenderType;
import com.NiceMan9018.AetherionCore.aetherion_core.chunk.TerrainRenderer;
import com.NiceMan9018.AetherionCore.aetherion_core.chunk.graph.RenderSection;
import com.NiceMan9018.AetherionCore.aetherion_core.debug.TerrainProfiler;
import com.NiceMan9018.AetherionCore.aetherion_core.nativepack.NativePacks;
import com.NiceMan9018.AetherionCore.aetherion_core.nativepack.PackManifest;
import com.NiceMan9018.AetherionCore.aetherion_core.portal.PortalRenderer;
import com.NiceMan9018.AetherionCore.aetherion_core.shader.pipeline.PackPipelines;
import com.NiceMan9018.AetherionCore.aetherion_core.world.WorldContextManager;
import com.llamalad7.mixinextras.sugar.Local;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.SheetedDecalTextureGenerator;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.blaze3d.vertex.VertexMultiConsumer;
import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import java.util.List;
import java.util.SortedSet;
import javax.annotation.Nullable;
import net.minecraft.client.Camera;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderBuffers;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderDispatcher;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.client.resources.model.ModelBakery;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.BlockDestructionProgress;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.client.ClientHooks;
import org.joml.Matrix4f;
import org.objectweb.asm.Opcodes;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import com.NiceMan9018.AetherionCore.aetherion_core.shader.geometry.RenderPhase;
import com.NiceMan9018.AetherionCore.aetherion_core.shader.geometry.DrawIds;
import com.NiceMan9018.AetherionCore.aetherion_core.shader.geometry.EntityBatches;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Hands vanilla's terrain work to {@link TerrainRenderer} while it is active. Every hook falls through
 * to vanilla when it is not (setting off, GPU below OpenGL 3.3, or a secondary world's renderer), so
 * switching the setting only needs {@code allChanged()}.
 *
 * <p>What stays vanilla: sky, clouds, weather, entities, particles, block outlines, and the
 * {@code RenderLevelStageEvent} stages, which are still posted after each terrain layer.
 */
@Mixin(LevelRenderer.class)
public abstract class LevelRendererMixin {
    @Shadow
    private net.minecraft.client.renderer.PostChain transparencyChain;

    @Shadow @Final private Minecraft minecraft;
    @Shadow @Nullable private ClientLevel level;
    @Shadow private int lastViewDistance;
    @Shadow private int ticks;
    @Shadow @Final private RenderBuffers renderBuffers;
    @Shadow @Final private BlockEntityRenderDispatcher blockEntityRenderDispatcher;
    @Shadow @Final private Long2ObjectMap<SortedSet<BlockDestructionProgress>> destructionProgress;

    @Shadow public abstract void allChanged();

    @Shadow public abstract Frustum getFrustum();

    @Unique
    @Nullable
    private TerrainRenderer aetherion$terrain;

    /** The world the last rebuild was for: another one for the same world means that settings changed. */
    @Unique
    @Nullable
    private ClientLevel aetherion$builtFor;

    // ------------------------------------------------------------------ lifecycle

    /** Vanilla's own sections are needed after all: Aetherion's renderer did not start. */
    @Unique
    private boolean aetherion$vanillaSections;

    /**
     * Vanilla makes a section with five vertex buffers for every place within the render distance, 15,000 at
     * distance 12, and throws them all away at the next rebuild: 40-80 ms, most of the hitch when walking
     * through a portal. While Aetherion draws the terrain nothing reads them, so there is one column only.
     */
    @WrapOperation(method = "allChanged", at = @At(value = "NEW", target = "net/minecraft/client/renderer/ViewArea"))
    private net.minecraft.client.renderer.ViewArea aetherion$smallViewArea(
            net.minecraft.client.renderer.chunk.SectionRenderDispatcher dispatcher, net.minecraft.world.level.Level world, int viewDistance,
            LevelRenderer renderer, Operation<net.minecraft.client.renderer.ViewArea> original) {
        boolean unused = !aetherion$vanillaSections && minecraft.levelRenderer == renderer && TerrainRenderer.expected(level);
        return original.call(dispatcher, world, unused ? 0 : viewDistance, renderer);
    }

    @Inject(method = "allChanged", at = @At("TAIL"))
    private void aetherion$rebuild(CallbackInfo ci) {
        TerrainRenderer.allChangedCalls++;
        if (aetherion$terrain != null && com.NiceMan9018.AetherionCore.aetherion_core.world.WorldContextManager.get().parkTerrain(aetherion$terrain)) {
            aetherion$terrain = null; // the world just left through a portal: the view back goes on with it
        }
        aetherion$destroy();
        LevelRenderer self = (LevelRenderer) (Object) this;
        if (level != null && minecraft.levelRenderer == self) {
            boolean again = aetherion$builtFor == level;
            if (again) {
                TerrainRenderer.settingsChanged();
            }
            aetherion$builtFor = level;
            boolean expected = TerrainRenderer.expected(level);
            aetherion$terrain = aetherion$vanillaSections ? null : TerrainRenderer.create(minecraft, level, self);
            if (again && aetherion$terrain != null) {
                aetherion$terrain.fillFirstFrame();
            }
            if (expected && aetherion$terrain == null && !aetherion$vanillaSections) {
                aetherion$vanillaSections = true;
                try {
                    allChanged();
                } finally {
                    aetherion$vanillaSections = false;
                }
            }
        }
    }

    @Inject(method = "setLevel", at = @At("TAIL"))
    private void aetherion$setLevel(@Nullable ClientLevel newLevel, CallbackInfo ci) {
        if (newLevel == null) {
            aetherion$builtFor = null;
            aetherion$destroy();
        }
    }

    @Inject(method = "close", at = @At("TAIL"))
    private void aetherion$close(CallbackInfo ci) {
        aetherion$destroy();
    }

    @Unique
    private void aetherion$destroy() {
        if (aetherion$terrain != null) {
            aetherion$terrain.close();
            aetherion$terrain = null;
        }
    }

    // ------------------------------------------------------------------ per frame

    @Inject(method = "setupRender", at = @At("HEAD"), cancellable = true)
    private void aetherion$setupRender(Camera camera, Frustum frustum, boolean hasCapturedFrustum, boolean isSpectator,
                                       CallbackInfo ci) {
        TerrainProfiler.begin(TerrainProfiler.Stage.SETUP);
        if (aetherion$terrain == null) {
            return;
        }
        ci.cancel();
        // The two pieces of vanilla's setupRender that are not about sections:
        if (minecraft.options.getEffectiveRenderDistance() != lastViewDistance) {
            allChanged();
            if (aetherion$terrain == null) {
                return;
            }
        }
        Entity.setViewScale(Mth.clamp(minecraft.options.getEffectiveRenderDistance() / 8.0, 1.0, 2.5)
                * minecraft.options.entityDistanceScaling().get());
        aetherion$terrain.beginFrame(camera, frustum, isSpectator);
        // Shader pack shadow pass: needs this frame's terrain state, and runs before any terrain is drawn.
        PackPipelines.renderShadows(aetherion$terrain, camera.getPosition());
        NativePacks.renderShadows(aetherion$terrain, camera.getPosition());
        TerrainProfiler.end(TerrainProfiler.Stage.SETUP);
    }

    @Inject(method = "setupRender", at = @At("RETURN"))
    private void aetherion$setupRenderEnd(Camera camera, Frustum frustum, boolean hasCapturedFrustum, boolean isSpectator,
                                          CallbackInfo ci) {
        TerrainProfiler.end(TerrainProfiler.Stage.SETUP); // vanilla path only; Aetherion's returns above
    }

    @Inject(method = "compileSections", at = @At("RETURN"))
    private void aetherion$compileSectionsEnd(Camera camera, CallbackInfo ci) {
        TerrainProfiler.end(TerrainProfiler.Stage.COMPILE);
    }

    @Inject(method = "renderSectionLayer", at = @At("RETURN"))
    private void aetherion$renderSectionLayerEnd(RenderType type, double x, double y, double z, Matrix4f modelView,
                                                 Matrix4f projection, CallbackInfo ci) {
        TerrainProfiler.gpuEnd();
        TerrainProfiler.end(TerrainProfiler.Stage.LAYERS);
    }

    @Inject(method = "compileSections", at = @At("HEAD"), cancellable = true)
    private void aetherion$compileSections(Camera camera, CallbackInfo ci) {
        TerrainProfiler.begin(TerrainProfiler.Stage.COMPILE);
        if (aetherion$terrain != null) {
            ci.cancel();
        }
    }

    /**
     * {@code order} above the default (1000) puts this after other mods' hooks at the same place, which
     * would otherwise be skipped by the cancel: Distant Horizons draws its terrain from one.
     */
    @Inject(method = "renderSectionLayer", at = @At("HEAD"), cancellable = true, order = 1500)
    private void aetherion$renderSectionLayer(RenderType type, double x, double y, double z, Matrix4f modelView,
                                              Matrix4f projection, CallbackInfo ci) {
        PackPipelines.afterDistantHorizons();
        TerrainProfiler.begin(TerrainProfiler.Stage.LAYERS);
        TerrainProfiler.gpuBegin();
        if (aetherion$terrain == null) {
            return;
        }
        ci.cancel();
        RenderType state = com.NiceMan9018.AetherionCore.aetherion_core.shader.pipeline.PackPipelines.routing || NativePacks.routing
                ? com.NiceMan9018.AetherionCore.aetherion_core.chunk.TerrainLayer.packState(type) : type;
        state.setupRenderState();
        aetherion$terrain.drawLayer(type, x, y, z, modelView, projection);
        TerrainProfiler.gpuEnd();
        ClientHooks.dispatchRenderStage(type, (LevelRenderer) (Object) this, modelView, projection, ticks,
                minecraft.gameRenderer.getMainCamera(), getFrustum());
        state.clearRenderState();
        TerrainProfiler.end(TerrainProfiler.Stage.LAYERS);
    }

    /**
     * Vanilla renders block entities by walking its own visible-section list, which is empty while
     * Aetherion is active, so they are rendered here from Aetherion's list at the same point.
     */
    @Inject(method = "renderLevel", at = @At(value = "INVOKE_STRING",
            target = "Lnet/minecraft/util/profiling/ProfilerFiller;popPush(Ljava/lang/String;)V",
            args = "ldc=blockentities", shift = At.Shift.AFTER))
    private void aetherion$renderBlockEntities(DeltaTracker deltaTracker, boolean renderBlockOutline, Camera camera,
                                               GameRenderer gameRenderer, LightTexture lightTexture,
                                               Matrix4f frustumMatrix, Matrix4f projectionMatrix, CallbackInfo ci,
                                               @Local PoseStack poseStack,
                                               @Local MultiBufferSource.BufferSource bufferSource,
                                               @Local Frustum frustum) {
        if (aetherion$terrain == null) {
            return;
        }
        TerrainProfiler.begin(TerrainProfiler.Stage.BLOCK_ENTITIES);
        com.NiceMan9018.AetherionCore.aetherion_core.gpu.vertex.FastQuadWriter.mainView = minecraft.levelRenderer == (Object) this;
        aetherion$drawBlockEntities(deltaTracker, camera, poseStack, bufferSource, frustum);
        com.NiceMan9018.AetherionCore.aetherion_core.gpu.vertex.FastQuadWriter.mainView = false;
        TerrainProfiler.end(TerrainProfiler.Stage.BLOCK_ENTITIES);
    }

    /**
     * Secondary worlds seen through portals (stencil routing): after the player's opaque world,
     * entities and block entities are flushed, before its translucent pass. Then the shader pack's
     * {@code deferred} passes. One field read each while dormant and without a pack.
     */
    @Inject(method = "renderLevel", at = @At(value = "FIELD",
            target = "Lnet/minecraft/client/renderer/LevelRenderer;transparencyChain:Lnet/minecraft/client/renderer/PostChain;",
            opcode = Opcodes.GETFIELD, ordinal = 0))
    private void aetherion$renderPortals(DeltaTracker deltaTracker, boolean renderBlockOutline, Camera camera,
                                         GameRenderer gameRenderer, LightTexture lightTexture,
                                         Matrix4f frustumMatrix, Matrix4f projectionMatrix, CallbackInfo ci,
                                         @Local Frustum frustum) {
        if (minecraft.levelRenderer != (Object) this) {
            return;
        }
        if (WorldContextManager.secondaryActive()) {
            RenderPhase phase = RenderPhase.current();
            RenderPhase.set(RenderPhase.NONE);
            boolean routing = NativePacks.routing;
            NativePacks.routing = false; // on again for what a pack draws of the other worlds: NativePacks.drawFar
            PortalRenderer.render(minecraft, camera, frustum, frustumMatrix, projectionMatrix,
                    deltaTracker.getGameTimeDeltaPartialTick(false));
            NativePacks.routing = routing && NativePacks.drawsWorlds(); // it may have failed there
            RenderPhase.set(phase);
        }
        PackPipelines.markPortals(minecraft);
        if (transparencyChain != null) {
            PackPipelines.afterOpaque(minecraft); // Fabulous has no particle pass before translucents
            NativePacks.afterOpaque(minecraft);
        }
    }

    /** The shader pack's {@code deferred} passes (IP.5): after the opaque particles, which they light too. */
    @Inject(method = "renderLevel", at = @At(value = "INVOKE_STRING",
            target = "Lnet/minecraft/util/profiling/ProfilerFiller;popPush(Ljava/lang/String;)V", args = "ldc=translucent"))
    private void aetherion$beforeTranslucents(DeltaTracker deltaTracker, boolean renderBlockOutline, Camera camera,
                                              GameRenderer gameRenderer, LightTexture lightTexture,
                                              Matrix4f frustumMatrix, Matrix4f projectionMatrix, CallbackInfo ci) {
        if (transparencyChain == null && minecraft.levelRenderer == (Object) this) {
            PackPipelines.afterOpaque(minecraft);
            NativePacks.afterOpaque(minecraft);
        }
    }

    /** A pack in Aetherion's format that draws its own sky: before other mods' hooks, which would draw theirs under it. */
    @Inject(method = "renderSky", at = @At("HEAD"), cancellable = true, order = 500)
    private void aetherion$ownSky(CallbackInfo ci) {
        if (minecraft.levelRenderer == (Object) this && NativePacks.replaces(PackManifest.SKY)) {
            ci.cancel();
        }
    }

    @Inject(method = "renderClouds", at = @At("HEAD"), cancellable = true, order = 500)
    private void aetherion$ownClouds(CallbackInfo ci) {
        if (minecraft.levelRenderer == (Object) this && NativePacks.replaces(PackManifest.CLOUDS)) {
            ci.cancel();
        }
    }

    /**
     * Fabulous graphics puts the picture together from targets of its own. While a pack draws the world there is nothing in
     * them, and the last step would overwrite the depth buffer, which the pack's last passes read.
     */
    @WrapOperation(method = "renderLevel", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/PostChain;process(F)V"))
    private void aetherion$noFabulousPicture(net.minecraft.client.renderer.PostChain chain, float partialTick, Operation<Void> original) {
        if (chain == transparencyChain && minecraft.levelRenderer == (Object) this && (PackPipelines.routing || NativePacks.drawsWorlds())) {
            return;
        }
        original.call(chain, partialTick);
    }

    /** Particle order (IP.5, {@link ParticleOrdering}): the pass before the translucent terrain. */
    @WrapOperation(method = "renderLevel", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/particle/ParticleEngine;render(Lnet/minecraft/client/renderer/LightTexture;Lnet/minecraft/client/Camera;FLnet/minecraft/client/renderer/culling/Frustum;Ljava/util/function/Predicate;)V",
            ordinal = 1))
    private void aetherion$particlesBefore(ParticleEngine engine, LightTexture lightTexture, Camera camera, float partialTick,
                                           Frustum frustum, Predicate<ParticleRenderType> types, Operation<Void> original) {
        ParticleOrdering ordering = PackPipelines.particleOrdering();
        if (ordering != ParticleOrdering.AFTER) {
            PackPipelines.countParticlePass();
            original.call(engine, lightTexture, camera, partialTick, frustum,
                    ordering == ParticleOrdering.BEFORE ? aetherion$allParticles : types);
        }
    }

    /** Particle order: the pass after the translucent terrain. */
    @WrapOperation(method = "renderLevel", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/particle/ParticleEngine;render(Lnet/minecraft/client/renderer/LightTexture;Lnet/minecraft/client/Camera;FLnet/minecraft/client/renderer/culling/Frustum;Ljava/util/function/Predicate;)V",
            ordinal = 2))
    private void aetherion$particlesAfter(ParticleEngine engine, LightTexture lightTexture, Camera camera, float partialTick,
                                          Frustum frustum, Predicate<ParticleRenderType> types, Operation<Void> original) {
        ParticleOrdering ordering = PackPipelines.particleOrdering();
        if (ordering == ParticleOrdering.BEFORE) {
            return;
        }
        PackPipelines.countParticlePass();
        if (ordering == ParticleOrdering.AFTER) {
            original.call(engine, lightTexture, camera, partialTick, frustum, aetherion$allParticles);
            return;
        }
        RenderPhase phase = RenderPhase.current();
        if (phase == RenderPhase.PARTICLES) {
            RenderPhase.set(RenderPhase.PARTICLES_TRANSLUCENT);
        }
        original.call(engine, lightTexture, camera, partialTick, frustum, types);
        RenderPhase.set(phase);
    }

    @Unique
    private static final Predicate<ParticleRenderType> aetherion$allParticles = type -> true;

    /** Shader pack pipeline (Phase 4b): targets cleared and {@code prepare} passes run. */
    @Inject(method = "renderLevel", at = @At("HEAD"))
    private void aetherion$beginLevel(DeltaTracker deltaTracker, boolean renderBlockOutline, Camera camera,
                                      GameRenderer gameRenderer, LightTexture lightTexture,
                                      Matrix4f frustumMatrix, Matrix4f projectionMatrix, CallbackInfo ci) {
        if (minecraft.levelRenderer == (Object) this) {
            RenderPhase.set(RenderPhase.NONE);
            PortalRenderer.placeViewer(camera);
            if (WorldContextManager.secondaryActive()) {
                PortalRenderer.drawAhead(minecraft, camera, frustumMatrix, projectionMatrix,
                        deltaTracker.getGameTimeDeltaPartialTick(false));
            }
            PackPipelines.beginLevel(minecraft, camera, frustumMatrix, projectionMatrix);
            NativePacks.beginLevel(minecraft, camera, frustumMatrix, projectionMatrix);
        }
    }

    /**
     * Render phase for shader packs (4b.5): every profiler section switch of {@code renderLevel}
     * names what vanilla draws next. Observes the argument only.
     */
    @ModifyArg(method = "renderLevel", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/util/profiling/ProfilerFiller;popPush(Ljava/lang/String;)V"))
    private String aetherion$phase(String section) {
        if (minecraft.levelRenderer == (Object) this) {
            RenderPhase.set(switch (section) {
                case "sky" -> RenderPhase.SKY;
                case "terrain" -> RenderPhase.TERRAIN_SOLID;
                case "entities" -> RenderPhase.ENTITIES;
                case "blockentities" -> RenderPhase.BLOCK_ENTITIES;
                case "destroyProgress" -> RenderPhase.DESTROY;
                case "outline" -> RenderPhase.OUTLINE;
                case "translucent" -> RenderPhase.TERRAIN_TRANSLUCENT;
                case "string" -> RenderPhase.TRIPWIRE;
                case "particles", "solid_particles" -> RenderPhase.PARTICLES;
                case "clouds" -> RenderPhase.CLOUDS;
                case "weather" -> RenderPhase.WEATHER;
                default -> RenderPhase.NONE;
            });
        }
        return section;
    }

    /** {@code entityId} for shader packs (4b.5c): see {@code DrawIds}. Portal worlds draw outside the ENTITIES phase. */
    @Inject(method = "renderEntity", at = @At("HEAD"))
    private void aetherion$beginEntity(Entity entity, double camX, double camY, double camZ, float partialTick,
                                       PoseStack poseStack, MultiBufferSource bufferSource, CallbackInfo ci) {
        DrawIds.beginEntity(entity);
        if (minecraft.levelRenderer == (Object) this && RenderPhase.current() == RenderPhase.ENTITIES) {
            EntityBatches.beginEntity(renderBuffers.bufferSource());
            com.NiceMan9018.AetherionCore.aetherion_core.gpu.vertex.FastQuadWriter.mainView = true;
        }
    }

    @Inject(method = "renderEntity", at = @At("RETURN"))
    private void aetherion$endEntity(Entity entity, double camX, double camY, double camZ, float partialTick,
                                     PoseStack poseStack, MultiBufferSource bufferSource, CallbackInfo ci) {
        com.NiceMan9018.AetherionCore.aetherion_core.gpu.vertex.FastQuadWriter.mainView = false;
        DrawIds.endEntity();
    }

    /**
     * Entity culling (7.4): vanilla's entity loop asks only the frustum; an entity in sections the
     * occlusion search did not reach is hidden by terrain and skipped too. The shadow pass
     * ({@code ShadowEntities}) asks the dispatcher itself, so it keeps entities hidden from the camera.
     */
    @com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation(method = "renderLevel", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/entity/EntityRenderDispatcher;shouldRender(Lnet/minecraft/world/entity/Entity;Lnet/minecraft/client/renderer/culling/Frustum;DDD)Z"))
    private boolean aetherion$cullEntity(net.minecraft.client.renderer.entity.EntityRenderDispatcher dispatcher, Entity entity,
                                         Frustum frustum, double camX, double camY, double camZ,
                                         com.llamalad7.mixinextras.injector.wrapoperation.Operation<Boolean> original) {
        if (!original.call(dispatcher, entity, frustum, camX, camY, camZ) || entity != minecraft.getCameraEntity()
                && PortalRenderer.beforeOpening(entity.getBoundingBoxForCulling())) {
            return false;
        }
        return aetherion$terrain == null || minecraft.levelRenderer != (Object) this || !aetherion$terrain.entityOccluded(entity)
                && !aetherion$terrain.entityBehindWalls(entity);
    }

    /** Shader pack pipeline: {@code composite} and {@code final} passes onto the main framebuffer. */
    @Inject(method = "renderLevel", at = @At("TAIL"))
    private void aetherion$endLevel(DeltaTracker deltaTracker, boolean renderBlockOutline, Camera camera,
                                    GameRenderer gameRenderer, LightTexture lightTexture,
                                    Matrix4f frustumMatrix, Matrix4f projectionMatrix, CallbackInfo ci) {
        if (minecraft.levelRenderer == (Object) this) {
            RenderPhase.set(RenderPhase.NONE);
            PackPipelines.endLevel(minecraft);
            NativePacks.endLevel(minecraft);
            PortalRenderer.drawPictures(minecraft);
        }
    }

    @Unique
    private void aetherion$drawBlockEntities(DeltaTracker deltaTracker, Camera camera, PoseStack poseStack,
                                             MultiBufferSource.BufferSource bufferSource, Frustum frustum) {
        float partialTick = deltaTracker.getGameTimeDeltaPartialTick(false);
        Vec3 cameraPos = camera.getPosition();
        ObjectArrayList<RenderSection> visible = aetherion$terrain.visibleSections();
        for (int i = 0, n = visible.size(); i < n; i++) {
            List<BlockEntity> blockEntities = visible.get(i).blockEntities;
            for (int j = 0, m = blockEntities.size(); j < m; j++) {
                BlockEntity blockEntity = blockEntities.get(j);
                if (!ClientHooks.isBlockEntityRendererVisible(blockEntityRenderDispatcher, blockEntity, frustum)
                        || PortalRenderer.beforeOpening(new net.minecraft.world.phys.AABB(blockEntity.getBlockPos()))
                        || minecraft.levelRenderer == (Object) this && aetherion$terrain.blockEntityBehindWalls(blockEntity)) {
                    continue;
                }
                BlockPos pos = blockEntity.getBlockPos();
                MultiBufferSource buffers = bufferSource;
                poseStack.pushPose();
                poseStack.translate(pos.getX() - cameraPos.x, pos.getY() - cameraPos.y, pos.getZ() - cameraPos.z);
                SortedSet<BlockDestructionProgress> progress = destructionProgress.get(pos.asLong());
                if (progress != null && !progress.isEmpty()) {
                    int stage = progress.last().getProgress();
                    if (stage >= 0) {
                        VertexConsumer crumbling = new SheetedDecalTextureGenerator(
                                renderBuffers.crumblingBufferSource().getBuffer(ModelBakery.DESTROY_TYPES.get(stage)),
                                poseStack.last(), 1.0F);
                        buffers = type -> {
                            VertexConsumer base = bufferSource.getBuffer(type);
                            return type.affectsCrumbling() ? VertexMultiConsumer.create(crumbling, base) : base;
                        };
                    }
                }
                blockEntityRenderDispatcher.render(blockEntity, partialTick, poseStack, buffers);
                poseStack.popPose();
            }
        }
    }

    /** A world behind a portal draws its sky elsewhere: buffers nobody uses would only make the crossing slower, and vanilla never frees them. */
    @Inject(method = {"createStars", "createLightSky", "createDarkSky"}, at = @At("HEAD"), cancellable = true)
    private void aetherion$noFarSkyBuffers(CallbackInfo ci) {
        if ((Object) this instanceof com.NiceMan9018.AetherionCore.aetherion_core.world.secondary.DetachedLevelRenderer) {
            ci.cancel();
        }
    }

    /** Level events colour some of their particles, so they ask for them here; a world behind a portal has its own. */
    @com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod(
            method = "addParticleInternal(Lnet/minecraft/core/particles/ParticleOptions;ZZDDDDDD)Lnet/minecraft/client/particle/Particle;")
    private net.minecraft.client.particle.Particle aetherion$ownParticle(
            net.minecraft.core.particles.ParticleOptions options, boolean force, boolean decreased, double x, double y, double z,
            double xSpeed, double ySpeed, double zSpeed,
            com.llamalad7.mixinextras.injector.wrapoperation.Operation<net.minecraft.client.particle.Particle> original) {
        if ((Object) this instanceof com.NiceMan9018.AetherionCore.aetherion_core.world.secondary.DetachedLevelRenderer detached) {
            return detached.particles() == null ? null
                    : detached.particles().spawn(options, force, decreased, x, y, z, xSpeed, ySpeed, zSpeed);
        }
        return original.call(options, force, decreased, x, y, z, xSpeed, ySpeed, zSpeed);
    }

    // ------------------------------------------------------------------ queries and invalidation

    @Inject(method = "isSectionCompiled", at = @At("HEAD"), cancellable = true)
    private void aetherion$isSectionCompiled(BlockPos pos, CallbackInfoReturnable<Boolean> cir) {
        if (aetherion$terrain != null) {
            cir.setReturnValue(aetherion$terrain.isSectionBuilt(pos));
        }
    }

    @Inject(method = "setSectionDirty(IIIZ)V", at = @At("HEAD"))
    private void aetherion$setSectionDirty(int x, int y, int z, boolean important, CallbackInfo ci) {
        if (aetherion$terrain != null) {
            aetherion$terrain.markDirty(x, y, z, important);
        }
    }

    @Inject(method = "onChunkLoaded", at = @At("HEAD"))
    private void aetherion$onChunkLoaded(ChunkPos pos, CallbackInfo ci) {
        if (aetherion$terrain != null) {
            aetherion$terrain.invalidateGraph();
        }
    }

    @Inject(method = "needsUpdate", at = @At("HEAD"))
    private void aetherion$needsUpdate(CallbackInfo ci) {
        if (aetherion$terrain != null) {
            aetherion$terrain.invalidateGraph();
        }
    }

    @Inject(method = "getSectionStatistics", at = @At("HEAD"), cancellable = true)
    private void aetherion$statistics(CallbackInfoReturnable<String> cir) {
        if (aetherion$terrain != null) {
            cir.setReturnValue(aetherion$terrain.statistics());
        }
    }

    @Inject(method = "countRenderedSections", at = @At("HEAD"), cancellable = true)
    private void aetherion$countRendered(CallbackInfoReturnable<Integer> cir) {
        if (aetherion$terrain != null) {
            cir.setReturnValue(aetherion$terrain.renderedSections());
        }
    }

    @Inject(method = "hasRenderedAllSections", at = @At("HEAD"), cancellable = true)
    private void aetherion$allRendered(CallbackInfoReturnable<Boolean> cir) {
        if (aetherion$terrain != null) {
            cir.setReturnValue(aetherion$terrain.isIdle());
        }
    }
}
