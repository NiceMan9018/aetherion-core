package com.NiceMan9018.AetherionCore.aetherion_core.portal;

import com.NiceMan9018.AetherionCore.aetherion_core.chunk.compile.HiddenBlocks;
import it.unimi.dsi.fastutil.longs.LongIterator;
import it.unimi.dsi.fastutil.longs.LongSet;
import java.util.ArrayList;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.world.level.block.Portal;
import net.minecraft.world.level.block.RenderShape;
import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import java.util.SortedSet;
import com.mojang.blaze3d.vertex.SheetedDecalTextureGenerator;
import net.minecraft.client.resources.model.ModelBakery;
import net.minecraft.server.level.BlockDestructionProgress;
import com.NiceMan9018.AetherionCore.aetherion_core.api.viewport.PortalShape;
import com.NiceMan9018.AetherionCore.aetherion_core.api.viewport.PortalTransform;
import com.NiceMan9018.AetherionCore.aetherion_core.api.viewport.ViewportDescriptor;
import com.NiceMan9018.AetherionCore.aetherion_core.chunk.FogParams;
import com.NiceMan9018.AetherionCore.aetherion_core.chunk.TerrainLayer;
import com.NiceMan9018.AetherionCore.aetherion_core.chunk.TerrainRenderer;
import com.NiceMan9018.AetherionCore.aetherion_core.nativepack.NativePacks;
import com.NiceMan9018.AetherionCore.aetherion_core.nativepack.PackManifest;
import com.NiceMan9018.AetherionCore.aetherion_core.shader.geometry.DrawIds;
import com.NiceMan9018.AetherionCore.aetherion_core.shader.geometry.RenderPhase;
import com.NiceMan9018.AetherionCore.aetherion_core.shader.pipeline.PackPipelines;
import com.NiceMan9018.AetherionCore.aetherion_core.chunk.graph.RenderSection;
import com.NiceMan9018.AetherionCore.aetherion_core.world.ContextScope;
import com.NiceMan9018.AetherionCore.aetherion_core.world.RenderWorldContext;
import com.NiceMan9018.AetherionCore.aetherion_core.world.camera.VirtualCamera;
import com.mojang.blaze3d.platform.Lighting;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.logging.LogUtils;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import javax.annotation.Nullable;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.particle.ParticleRenderType;
import com.NiceMan9018.AetherionCore.aetherion_core.particle.ParticleCulling;
import com.NiceMan9018.AetherionCore.aetherion_core.shader.ParticleOrdering;
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderDispatcher;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.client.renderer.entity.EntityRenderDispatcher;
import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.material.FogType;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.client.ClientHooks;
import org.joml.Matrix4f;
import org.joml.Matrix4fStack;
import org.joml.Quaterniondc;
import org.joml.Quaternionf;
import org.joml.Vector4d;
import org.joml.Vector4f;
import org.lwjgl.opengl.GL11C;
import org.slf4j.Logger;

/**
 * Draws one secondary world from its virtual camera: terrain through Aetherion's renderer, entities
 * and block entities through vanilla's dispatchers (inside a {@link ContextScope}), with this world's fog and
 * lightmap. The router ({@link PortalRenderer}) decides where on screen it lands. Created on the first
 * frame the world is seen and closed with its context. Render thread only.
 */
public final class SecondaryWorldRenderer implements AutoCloseable {
    private static final Logger LOGGER = LogUtils.getLogger();
    /** From this near the portal, all around its far end is meshed: the player may be there in a second. */
    private static final double ENTERING = 8.0;
    private static final int BLOCK_ENTITY_BUFFER_BYTES = 256 * 1024;

    private final RenderWorldContext context;
    @Nullable
    private TerrainRenderer terrain;
    private final Minecraft minecraft;
    private int radius;
    private final ContextLightmap lightmap = new ContextLightmap();
    private final ContextFog fog = new ContextFog();
    private final PortalCamera camera = new PortalCamera();
    private final PortalSky sky = new PortalSky();
    private final ByteBufferBuilder blockEntityBytes = new ByteBufferBuilder(BLOCK_ENTITY_BUFFER_BYTES);
    /** A buffer per render type: block entities with glint (enchanted items in frames) ask for two at once. */
    private final com.NiceMan9018.AetherionCore.aetherion_core.shader.pipeline.GroupedBuffers blockEntityTypes =
            new com.NiceMan9018.AetherionCore.aetherion_core.shader.pipeline.GroupedBuffers();
    private final MultiBufferSource.BufferSource blockEntityBuffers = MultiBufferSource.immediateWithBuffers(blockEntityTypes, blockEntityBytes);

    // Per frame, reused.
    private final Matrix4f modelView = new Matrix4f();
    private final Matrix4f portalRotation = new Matrix4f();
    private final Matrix4f inverseViewProjection = new Matrix4f();
    private final Quaternionf rotationScratch = new Quaternionf();
    private final float[] clipPlane = new float[4];
    private final FogParams savedVanillaFog = new FogParams();
    @Nullable
    private Frustum frustum;
    private Vec3 position = Vec3.ZERO;
    private Vec3 look = Vec3.ZERO;
    /** Where on the screen it shows. */
    private PortalOpening.Bounds opening = PortalOpening.Bounds.ALL;
    /** The portal's surface in the player's world, relative to the player's camera; null if that is through it. */
    @Nullable
    private Vector4f portalPlane;

    /** Counters for the F3 screen and the self-test. */
    public int blockEntitiesDrawn;
    public int entitiesDrawn;
    private final Set<EntityType<?>> failedTypes = new HashSet<>();
    public int framesDrawn;

    public SecondaryWorldRenderer(Minecraft minecraft, RenderWorldContext context) {
        this(minecraft, context, TerrainRenderer.createSecondary(minecraft, context.level(), context.detachedRenderer(),
                PackPipelines.drawsWorlds()));
    }

    /** With the terrain the world already has. */
    public SecondaryWorldRenderer(Minecraft minecraft, RenderWorldContext context, @Nullable TerrainRenderer terrain) {
        this.context = context;
        this.minecraft = minecraft;
        this.terrain = terrain;
    }

    @Nullable
    public TerrainRenderer terrain() {
        return terrain;
    }

    /** Gives the terrain away, with all changes known so far, before this renderer closes. */
    @Nullable
    public TerrainRenderer releaseTerrain() {
        TerrainRenderer released = terrain;
        terrain = null;
        if (released != null) {
            released.applyChanges(context.dirtySections());
        }
        return released;
    }

    /** The virtual camera in this world, as of the last frame (its terrain sorts translucency for it). */
    public Vec3 position() {
        return position;
    }

    public FogParams fog() {
        return fog.fog;
    }

    /**
     * Places the virtual camera and does the CPU work of the frame (uploads, graph search, culling,
     * command building). Returns false when there is nothing this world can draw.
     *
     * @param viewModelView A's camera rotation matrix ({@code renderLevel}'s frustum matrix)
     */
    public boolean prepare(Minecraft minecraft, Camera viewer, PortalShape shape, PortalTransform transform, int radius,
                           Matrix4f viewModelView, Matrix4f projection, float partialTick) {
        if (!terrainCurrent(minecraft)) {
            return false;
        }
        this.radius = radius;
        PortalShape.Rect surface = shape.surface();
        ClientLevel level = context.level();
        VirtualCamera virtual = context.camera();
        position = virtual.position();

        // B's view = A's view followed by the inverse portal rotation (camera-relative coordinates).
        Quaterniondc rotation = transform.rotation();
        rotationScratch.set((float) rotation.x(), (float) rotation.y(), (float) rotation.z(), (float) rotation.w()).conjugate();
        portalRotation.rotation(rotationScratch);
        modelView.set(viewModelView).mul(portalRotation);
        inverseViewProjection.set(projection).mul(modelView).invert();

        // Only what shows through the opening, which is at the same place on the screen in both worlds.
        boolean around = shape instanceof PortalShape.Around;
        opening = around ? PortalOpening.Bounds.ALL : PortalOpening.onScreen(surface, viewer.getPosition(), viewModelView, projection);
        portalPlane = around ? null : new Vector4f(surface.normal().toVector3f(),
                (float) surface.normal().dot(viewer.getPosition().subtract(surface.center())));
        Frustum f = new Frustum(modelView, PortalOpening.crop(projection, opening, 0.01F));
        f.prepare(position.x, position.y, position.z);
        frustum = f;
        Frustum wide = new Frustum(modelView, PortalOpening.crop(projection, opening, 0.25F));
        wide.prepare(position.x, position.y, position.z);
        terrain.limitTo(wide, transform.applyToPosition(surface.center()),
                surface.center().distanceToSqr(viewer.getPosition()) < ENTERING * ENTERING);

        Vector4d plane = virtual.clipPlane();
        clipPlane[0] = (float) plane.x;
        clipPlane[1] = (float) plane.y;
        clipPlane[2] = (float) plane.z;
        clipPlane[3] = (float) (plane.x * position.x + plane.y * position.y + plane.z * position.z + plane.w);

        look = transform.applyToDirection(new Vec3(viewer.getLookVector()));
        fog.update(level, position, context.state().eyeMedium, partialTick, radius, minecraft.options.getEffectiveRenderDistance(), look);
        lightmap.update(minecraft, level, partialTick);
        camera.place(position, look);

        terrain.applyChanges(context.dirtySections());
        terrain.beginFrame(position, f, !inSolid(level, position), radius, fog.fog);
        return true;
    }

    private static boolean inSolid(ClientLevel level, Vec3 position) {
        BlockPos eye = BlockPos.containing(position);
        return level.isLoaded(eye) && level.getBlockState(eye).isSolidRender(level, eye);
    }

    /** The portal is near but not on screen: the player may walk into it backwards. The chunks around its far end are meshed. */
    void prepareUnseen(Minecraft minecraft, PortalShape.Rect surface, PortalTransform transform, int radius) {
        if (!terrainCurrent(minecraft)) {
            return;
        }
        position = context.camera().position();
        terrain.applyChanges(context.dirtySections());
        terrain.limitTo(null, transform.applyToPosition(surface.center()), false);
        terrain.prepareUnseen(position, !inSolid(context.level(), position), radius);
    }

    /** Makes the terrain anew where it does not fit any more. */
    private boolean terrainCurrent(Minecraft minecraft) {
        if (terrain == null) {
            return false;
        }
        // Under a shader pack that draws geometry, the pack's programs draw this world too (Phase 4b.6):
        // they need the extended vertex, so the terrain is meshed again when that changes.
        if (terrain.extendedVertices() != PackPipelines.drawsWorlds() || !terrain.upToDate()) {
            terrain.close();
            terrain = TerrainRenderer.createSecondary(minecraft, context.level(), context.detachedRenderer(),
                    PackPipelines.drawsWorlds());
            if (terrain == null) {
                return false;
            }
        }
        return true;
    }

    /**
     * This world's sky over its fog colour, written at the far plane. Under a shader pack that draws
     * geometry it is a gradient: the pack's own passes draw over sky pixels.
     */
    void drawSky(PortalProgram program, Matrix4f projection, float partialTick) {
        boolean pack = packDraws();
        if (pack) {
            PackPipelines.clearPortalPixels(); // no data of the player's world behind the portal's sky
            PackPipelines.bindGbufferColor(); // the pack's colortex0, which replaces the main framebuffer's colour
        }
        boolean real = !pack && sky.available() && context.state().eyeMedium == FogType.NONE;
        program.drawSky(inverseViewProjection, fog.fog.color, fog.sky, fog.skyGradient && !real);
        if (pack) {
            minecraft.getMainRenderTarget().bindWrite(false);
        }
        if (real) {
            PortalProgram.restoreVanillaState();
            RenderSystem.depthFunc(GL11C.GL_LEQUAL);
            sky.draw(minecraft, context.level(), camera, modelView, projection, fog.fog, radius, partialTick);
        }
    }

    /** True while a shader pack draws geometry and this world's terrain carries the vertex its programs read. */
    boolean packDraws() {
        return PackPipelines.drawsWorlds() && terrain != null && terrain.extendedVertices();
    }

    /**
     * Draws the world with its own dimension's shader pipeline into the current main render target, all of it: see
     * {@link PackPipelines#drawFar}. After {@link #prepare}. Returns false if that failed.
     *
     * @param viewModelView the player's camera rotation
     */
    boolean drawPicture(Minecraft minecraft, Camera viewer, Matrix4f viewModelView, Matrix4f projection, float partialTick) {
        return fromPlayersView(viewModelView, () -> PackPipelines.drawFar(context.level(), position, look, context.state().eyeMedium,
                modelView, projection, fog.fog, viewer, partialTick, fog.sight,
                passes(minecraft, viewer, projection, partialTick, () -> PackPipelines.renderShadows(terrain, position))));
    }

    /**
     * Draws the world into the player's picture with a pack in Aetherion's own format, all of it, like the player's own:
     * see {@link NativePacks#drawFar}. After {@link #prepare}.
     *
     * @param viewModelView the player's camera rotation
     * @param mark          what the portal's pixels have in the stencil
     */
    void drawInto(Minecraft minecraft, Camera viewer, Matrix4f viewModelView, Matrix4f projection, float partialTick, int mark) {
        fromPlayersView(viewModelView, () -> {
            NativePacks.drawFar(new NativePacks.FarView(context.level(), position, context.viewStart(viewer.getPosition()),
                            context.state().eyeMedium, modelView, projection, fog.fog, fog.packSight * 16.0F, mark, opening,
                            new Vector4f(clipPlane), portalPlane), viewer, partialTick,
                    passes(minecraft, viewer, projection, partialTick, () -> NativePacks.renderShadows(terrain, position)));
            return true;
        });
    }

    /** With the player's camera on the matrix stack, as in {@code renderLevel}: the objects turn it by the portal's rotation. */
    private boolean fromPlayersView(Matrix4f viewModelView, BooleanSupplier draw) {
        RenderPhase saved = RenderPhase.current();
        Matrix4fStack stack = RenderSystem.getModelViewStack();
        stack.pushMatrix().identity().mul(viewModelView);
        RenderSystem.applyModelViewMatrix();
        try {
            return draw.getAsBoolean();
        } finally {
            GlClip.disable();
            RenderPhase.set(saved);
            stack.popMatrix();
            RenderSystem.applyModelViewMatrix();
            framesDrawn++;
        }
    }

    /** What there is to draw of this world, for a pack that draws it like the player's. */
    private PackPipelines.FarPasses passes(Minecraft minecraft, Camera viewer, Matrix4f projection, float partialTick, Runnable shadowMaps) {
        ClientLevel level = context.level();
        boolean clear = context.state().eyeMedium == FogType.NONE;
        return new PackPipelines.FarPasses() {
            @Override
            public void sky() {
                if (clear && sky.available() && !NativePacks.replaces(PackManifest.SKY)) {
                    RenderPhase.set(RenderPhase.SKY);
                    sky.draw(minecraft, level, camera, modelView, projection, fog.fog, radius, partialTick);
                }
            }

            @Override
            public void shadows() {
                RenderPhase.set(RenderPhase.NONE);
                try (ContextScope ignored = ContextScope.enter(context)) {
                    minecraft.getEntityRenderDispatcher().prepare(level, camera, null);
                    minecraft.getBlockEntityRenderDispatcher().prepare(level, camera, null);
                    shadowMaps.run();
                } finally {
                    minecraft.getBlockEntityRenderDispatcher().prepare(minecraft.level, viewer, minecraft.hitResult);
                    minecraft.getEntityRenderDispatcher().prepare(minecraft.level, viewer, minecraft.crosshairPickEntity);
                }
            }

            @Override
            public void opaque() {
                drawOpaque(minecraft, viewer, projection, partialTick, true);
                drawParticles(minecraft, partialTick, false);
                RenderPhase.set(RenderPhase.NONE);
            }

            @Override
            public void translucent() {
                drawTranslucent(projection, true);
                drawParticles(minecraft, partialTick, true);
                if (clear && !NativePacks.replaces(PackManifest.CLOUDS)) {
                    RenderPhase.set(RenderPhase.CLOUDS);
                    sky.drawClouds(minecraft, level, position, modelView, projection, fog.fog, partialTick);
                }
                drawWeather(minecraft, viewer, partialTick);
                RenderPhase.set(RenderPhase.NONE);
            }
        };
    }

    private void drawOpaque(Minecraft minecraft, Camera viewer, Matrix4f projection, float partialTick, boolean pack) {
        // Plants have a front and a back in the same place: without culling they fight over every pixel.
        RenderSystem.enableCull();
        GlClip.enable();
        RenderPhase.set(RenderPhase.TERRAIN_SOLID);
        drawLayer(TerrainLayer.SOLID, projection, pack);
        drawLayer(TerrainLayer.CUTOUT_MIPPED, projection, pack);
        drawLayer(TerrainLayer.CUTOUT, projection, pack);
        GlClip.disable();
        drawObjects(minecraft, viewer, partialTick);
    }

    private void drawTranslucent(Matrix4f projection, boolean pack) {
        RenderSystem.enableCull();
        GlClip.enable();
        RenderPhase.set(RenderPhase.TERRAIN_TRANSLUCENT);
        drawLayer(TerrainLayer.TRANSLUCENT, projection, pack);
        RenderPhase.set(RenderPhase.TRIPWIRE);
        drawLayer(TerrainLayer.TRIPWIRE, projection, pack);
        GlClip.disable();
    }

    /**
     * Draws the world: opaque layers, entities, block entities, then translucent layers. The caller has set the
     * stencil test so only the portal's pixels are touched.
     */
    /** @param flag the portal's stencil bit, which is also its dimension flag value */
    void drawWorld(Minecraft minecraft, Camera viewer, Matrix4f projection, float partialTick, int flag) {
        boolean pack = packDraws();
        RenderPhase saved = RenderPhase.current();
        if (pack) {
            // Into the G-buffer through the pack's gbuffers programs, with this world's uniforms.
            PackPipelines.beginPortalWorld(context, flag, context.level(), position, modelView, projection, fog.fog, viewer,
                    partialTick, fog.sight);
        }
        try {
            drawOpaque(minecraft, viewer, projection, partialTick, pack);
            drawParticles(minecraft, partialTick, false);
            drawTranslucent(projection, pack);
            drawParticles(minecraft, partialTick, true);
            if (!pack && context.state().eyeMedium == FogType.NONE) {
                sky.drawClouds(minecraft, context.level(), position, modelView, projection, fog.fog, partialTick);
            }
            drawWeather(minecraft, viewer, partialTick);
        } finally {
            RenderPhase.set(saved);
            if (pack) {
                PackPipelines.endPortalWorld();
            }
        }
        framesDrawn++;
    }

    /** This world's particles, in the order the pack asks for: the pass before the translucent terrain, or the one after. */
    private void drawParticles(Minecraft minecraft, float partialTick, boolean afterTranslucent) {
        ParticleOrdering ordering = PackPipelines.particleOrdering();
        WorldParticles particles = context.detachedRenderer() == null ? null : context.detachedRenderer().particles();
        if (particles == null || particles.failed() || particles.count() == 0
                || ordering == (afterTranslucent ? ParticleOrdering.BEFORE : ParticleOrdering.AFTER)) {
            return;
        }
        Predicate<ParticleRenderType> types = ordering == ParticleOrdering.MIXED ? type -> type.isTranslucent() == afterTranslucent : type -> true;
        RenderPhase.set(afterTranslucent ? RenderPhase.PARTICLES_TRANSLUCENT : RenderPhase.PARTICLES);
        Matrix4fStack stack = RenderSystem.getModelViewStack();
        savedVanillaFog.captureVanilla();
        fog.fog.applyToVanilla();
        LightmapOverride.texture = lightmap.id();
        stack.pushMatrix();
        stack.mul(portalRotation);
        RenderSystem.applyModelViewMatrix();
        try (ContextScope ignored = ContextScope.enter(context)) {
            particles.with(() -> ParticleCulling.drawFar(terrain, clipPlane, () -> minecraft.particleEngine.render(
                    minecraft.gameRenderer.lightTexture(), camera, partialTick, frustum, types)));
        } catch (RuntimeException e) {
            particles.fail(e);
        } finally {
            stack.popMatrix();
            RenderSystem.applyModelViewMatrix();
            LightmapOverride.texture = 0;
            savedVanillaFog.applyToVanilla();
            RenderSystem.depthMask(true);
            RenderSystem.disableBlend();
            RenderSystem.defaultBlendFunc();
        }
    }

    private void drawWeather(Minecraft minecraft, Camera viewer, float partialTick) {
        ViewportDescriptor descriptor = context.steeringDescriptor();
        if (descriptor == null) {
            return;
        }
        RenderPhase.set(RenderPhase.WEATHER);
        LightmapOverride.texture = lightmap.id();
        try {
            sky.drawWeather(minecraft, context.level(), position, WorldParticles.exitPoint(descriptor, viewer.getPosition()),
                    context.camera().clipPlane(), modelView, fog.fog, partialTick);
        } finally {
            LightmapOverride.texture = 0;
        }
    }

    private void drawLayer(TerrainLayer layer, Matrix4f projection, boolean pack) {
        RenderType type = pack ? TerrainLayer.packState(layer.renderType()) : layer.renderType();
        if (pack) {
            LightmapOverride.texture = lightmap.id(); // the pack's program reads the lightmap the render type binds
        }
        try {
            type.setupRenderState();
            terrain.drawLayer(layer, position.x, position.y, position.z, modelView, projection, fog.fog, lightmap.id(),
                    clipPlane);
            type.clearRenderState();
        } finally {
            LightmapOverride.texture = 0;
        }
    }

    /** For the self-test. */
    public static long cracksDrawn;

    /** Entities and block entities, through vanilla's dispatchers. */
    private void drawObjects(Minecraft minecraft, Camera viewer, float partialTick) {
        blockEntitiesDrawn = 0;
        entitiesDrawn = 0;
        ViewportDescriptor descriptor = context.steeringDescriptor();
        boolean entities = descriptor != null && descriptor.flags().contains(ViewportDescriptor.Flag.ENTITIES)
                && context.level().getEntityCount() > 0;
        ObjectArrayList<RenderSection> visible = terrain.visibleSections();
        boolean any = false;
        for (int i = 0, n = visible.size(); i < n && !any; i++) {
            any = !visible.get(i).blockEntities.isEmpty();
        }
        var cracks = context.detachedRenderer().cracks();
        List<Entity> passing = passing(minecraft, viewer);
        List<BlockPos> portals = innerPortals();
        if (!any && !entities && cracks.isEmpty() && passing.isEmpty() && portals.isEmpty()) {
            return;
        }
        BlockEntityRenderDispatcher dispatcher = minecraft.getBlockEntityRenderDispatcher();
        Matrix4fStack modelViewStack = RenderSystem.getModelViewStack();
        savedVanillaFog.captureVanilla();
        fog.fog.applyToVanilla();
        LightmapOverride.texture = lightmap.id();
        modelViewStack.pushMatrix();
        modelViewStack.mul(portalRotation); // the stack already holds A's view; B's is A's × inverse rotation
        RenderSystem.applyModelViewMatrix();
        setupLighting(context.level());
        try (ContextScope ignored = ContextScope.enter(context)) {
            if (entities) {
                RenderPhase.set(RenderPhase.ENTITIES);
                drawEntities(minecraft, partialTick);
            }
            if (!passing.isEmpty()) {
                RenderPhase.set(RenderPhase.ENTITIES);
                drawPassing(minecraft, viewer, passing, partialTick);
            }
            RenderPhase.set(RenderPhase.BLOCK_ENTITIES);
            dispatcher.prepare(context.level(), camera, null);
            PoseStack pose = new PoseStack();
            for (int i = 0, n = visible.size(); i < n; i++) {
                List<BlockEntity> blockEntities = visible.get(i).blockEntities;
                for (int j = 0, m = blockEntities.size(); j < m; j++) {
                    BlockEntity blockEntity = blockEntities.get(j);
                    BlockPos pos = blockEntity.getBlockPos();
                    if (behindExit(pos) || !ClientHooks.isBlockEntityRendererVisible(dispatcher, blockEntity, frustum)) {
                        continue;
                    }
                    pose.pushPose();
                    pose.translate(pos.getX() - position.x, pos.getY() - position.y, pos.getZ() - position.z);
                    dispatcher.render(blockEntity, partialTick, pose, blockEntityBuffers);
                    pose.popPose();
                    blockEntitiesDrawn++;
                }
            }
            for (BlockPos pos : portals) {
                pose.pushPose();
                pose.translate(pos.getX() - position.x, pos.getY() - position.y, pos.getZ() - position.z);
                minecraft.getBlockRenderer().renderSingleBlock(context.level().getBlockState(pos), pose, blockEntityBuffers,
                        LightTexture.FULL_BRIGHT, OverlayTexture.NO_OVERLAY);
                pose.popPose();
            }
            innerPortalsDrawn = portals.size();
            blockEntityBuffers.endBatch();
            blockEntityTypes.endFrame();
            if (!cracks.isEmpty()) {
                RenderPhase.set(RenderPhase.DESTROY);
                drawCracks(minecraft, cracks, pose);
            }
        } finally {
            modelViewStack.popMatrix();
            RenderSystem.applyModelViewMatrix();
            LightmapOverride.texture = 0;
            savedVanillaFog.applyToVanilla();
            setupLighting(minecraft.level);
            dispatcher.prepare(minecraft.level, viewer, minecraft.hitResult);
            minecraft.getEntityRenderDispatcher().prepare(minecraft.level, viewer, minecraft.crosshairPickEntity);
        }
    }

    /** Portal blocks drawn as they look in Minecraft, in the last frame (self-test). */
    public int innerPortalsDrawn;

    /**
     * Portals seen in this world through the opening. No view is drawn inside a view, and their blocks are left out of the
     * terrain while they have one of their own, which leaves an empty frame: they get their usual surface instead. Not the
     * one this view looks out of, whose blocks are on the exit's surface.
     */
    private List<BlockPos> innerPortals() {
        LongSet hidden = HiddenBlocks.in(context.level().dimension());
        if (hidden.isEmpty()) {
            return List.of();
        }
        List<BlockPos> found = new ArrayList<>();
        for (LongIterator it = hidden.iterator(); it.hasNext(); ) {
            BlockPos pos = BlockPos.of(it.nextLong());
            double beyondExit = clipPlane[0] * (pos.getX() + 0.5 - position.x) + clipPlane[1] * (pos.getY() + 0.5 - position.y)
                    + clipPlane[2] * (pos.getZ() + 0.5 - position.z) + clipPlane[3];
            if (beyondExit > 0.6 && context.level().getBlockState(pos).getRenderShape() == RenderShape.MODEL
                    && context.level().getBlockState(pos).getBlock() instanceof Portal && frustum.isVisible(new AABB(pos))) {
                found.add(pos);
            }
        }
        return found;
    }

    /** As vanilla's: the block's own faces again, with the cracks on them. */
    private void drawCracks(Minecraft minecraft, Long2ObjectMap<SortedSet<BlockDestructionProgress>> cracks, PoseStack pose) {
        MultiBufferSource.BufferSource buffers = minecraft.renderBuffers().crumblingBufferSource();
        for (Long2ObjectMap.Entry<SortedSet<BlockDestructionProgress>> entry : cracks.long2ObjectEntrySet()) {
            BlockPos pos = BlockPos.of(entry.getLongKey());
            if (entry.getValue().isEmpty() || behindExit(pos)) {
                continue;
            }
            pose.pushPose();
            pose.translate(pos.getX() - position.x, pos.getY() - position.y, pos.getZ() - position.z);
            minecraft.getBlockRenderer().renderBreakingTexture(context.level().getBlockState(pos), pos, context.level(), pose,
                    new SheetedDecalTextureGenerator(buffers.getBuffer(ModelBakery.DESTROY_TYPES.get(entry.getValue().last().getProgress())),
                            pose.last(), 1.0F), context.level().getModelData(pos));
            pose.popPose();
            cracksDrawn++;
        }
        buffers.endBatch();
    }

    /** The light directions on models, which the Nether has its own of (as at the start of vanilla's renderLevel). */
    private static void setupLighting(ClientLevel level) {
        if (level.effects().constantAmbientLight()) {
            Lighting.setupNetherLevel();
        } else {
            Lighting.setupLevel();
        }
    }

    /** As vanilla's entity loop: distance, view and occlusion, then the type's own renderer. */
    private void drawEntities(Minecraft minecraft, float partialTick) {
        EntityRenderDispatcher dispatcher = minecraft.getEntityRenderDispatcher();
        dispatcher.prepare(context.level(), camera, null);
        for (Entity entity : context.level().entitiesForRendering()) {
            if (failedTypes.contains(entity.getType()) || behindExit(entity)
                    || !dispatcher.shouldRender(entity, frustum, position.x, position.y, position.z)
                    || terrain.entityOccluded(entity)) {
                continue;
            }
            float partial = context.level().tickRateManager().isEntityFrozen(entity) ? 1.0F : partialTick;
            double x = Mth.lerp(partial, entity.xOld, entity.getX()) - position.x;
            double y = Mth.lerp(partial, entity.yOld, entity.getY()) - position.y;
            double z = Mth.lerp(partial, entity.zOld, entity.getZ()) - position.z;
            DrawIds.beginEntity(entity);
            try {
                dispatcher.render(entity, x, y, z, Mth.lerp(partial, entity.yRotO, entity.getYRot()), partial,
                        new PoseStack(), blockEntityBuffers, dispatcher.getPackedLightCoords(entity, partial));
                entitiesDrawn++;
            } catch (RuntimeException e) {
                // A renderer that cannot cope with a second world: leave its type out, keep the view.
                failedTypes.add(entity.getType());
                LOGGER.error("Drawing {} in {} failed; it is left out of portal views", entity.getType(),
                        context.level().dimension().location(), e);
            } finally {
                DrawIds.endEntity();
            }
        }
        blockEntityBuffers.endBatch();
    }

    /** How many of the player's world were in the opening in the last frame. For the self-test. */
    public int entitiesPassing;

    /**
     * Those of the player's world that are in the opening right now, the player too if the camera shows them. The part of them that
     * is past the surface is behind this world's picture, so it has to be drawn here.
     */
    private List<Entity> passing(Minecraft minecraft, Camera viewer) {
        entitiesPassing = 0;
        PortalShape.Rect rect = context.opening();
        if (rect == null || minecraft.level == null || context.exchange() <= 0.0F) {
            return List.of();
        }
        Vec3 right = rect.right().scale(rect.width() * 0.5);
        Vec3 up = rect.up().scale(rect.height() * 0.5);
        AABB surface = new AABB(rect.center().subtract(right).subtract(up), rect.center().add(right).add(up)).inflate(0.05);
        // Arms and heads reach out of the box things collide with.
        return minecraft.level.getEntities((Entity) null, surface.inflate(0.4), entity -> !failedTypes.contains(entity.getType())
                && entity.getBoundingBox().inflate(0.35).intersects(surface)
                && (entity != viewer.getEntity() || viewer.isDetached())
                && (!(entity instanceof net.minecraft.client.player.LocalPlayer) || entity == viewer.getEntity()));
    }

    /** At the same place on the screen as in the player's world, in this one's light. */
    private void drawPassing(Minecraft minecraft, Camera viewer, List<Entity> entities, float partialTick) {
        ViewportDescriptor descriptor = context.steeringDescriptor();
        if (descriptor == null) {
            return;
        }
        PortalTransform transform = descriptor.transform();
        EntityRenderDispatcher dispatcher = minecraft.getEntityRenderDispatcher();
        dispatcher.prepare(context.level(), camera, null);
        boolean shadows = minecraft.options.entityShadows().get();
        dispatcher.setRenderShadow(false); // it would look for ground where the thing is in the other world
        Vec3 from = viewer.getPosition();
        Quaterniondc turn = transform.rotation();
        try {
            for (Entity entity : entities) {
                float partial = minecraft.level.tickRateManager().isEntityFrozen(entity) ? 1.0F : partialTick;
                Vec3 at = entity.getPosition(partial);
                BlockPos lit = BlockPos.containing(transform.applyToPosition(at.add(0.0, entity.getEyeHeight(), 0.0)));
                int light = context.level().isLoaded(lit) ? net.minecraft.client.renderer.LevelRenderer.getLightColor(context.level(), lit)
                        : dispatcher.getPackedLightCoords(entity, partial);
                PoseStack pose = new PoseStack();
                pose.mulPose(new Quaternionf((float) turn.x(), (float) turn.y(), (float) turn.z(), (float) turn.w()));
                DrawIds.beginEntity(entity);
                try {
                    dispatcher.render(entity, at.x - from.x, at.y - from.y, at.z - from.z, Mth.lerp(partial, entity.yRotO, entity.getYRot()),
                            partial, pose, blockEntityBuffers, light);
                    entitiesPassing++;
                } catch (RuntimeException e) {
                    failedTypes.add(entity.getType());
                    LOGGER.error("Drawing {} on its way into {} failed; it is left out there", entity.getType(), context.level().dimension().location(), e);
                } finally {
                    DrawIds.endEntity();
                }
            }
            blockEntityBuffers.endBatch();
        } finally {
            dispatcher.setRenderShadow(shadows);
        }
    }

    /** Drawn without a clip plane too: left out when all of it is on the viewer's side of the exit. */
    private boolean behindExit(Entity entity) {
        AABB box = entity.getBoundingBoxForCulling();
        double x = (clipPlane[0] > 0.0F ? box.maxX : box.minX) - position.x;
        double y = (clipPlane[1] > 0.0F ? box.maxY : box.minY) - position.y;
        double z = (clipPlane[2] > 0.0F ? box.maxZ : box.minZ) - position.z;
        return clipPlane[0] * x + clipPlane[1] * y + clipPlane[2] * z + clipPlane[3] < 0.0;
    }

    /** Block entities are drawn without a clip plane, so ones on the viewer's side of the exit are skipped. */
    private boolean behindExit(BlockPos pos) {
        double x = pos.getX() + 0.5 - position.x;
        double y = pos.getY() + 0.5 - position.y;
        double z = pos.getZ() + 0.5 - position.z;
        return clipPlane[0] * x + clipPlane[1] * y + clipPlane[2] * z + clipPlane[3] < -0.5;
    }

    @Override
    public void close() {
        if (terrain != null) {
            terrain.close();
        }
        lightmap.close();
        sky.close();
        blockEntityTypes.closeAll();
        blockEntityBytes.close();
    }
}
