package com.NiceMan9018.AetherionCore.aetherion_core.world;

import com.NiceMan9018.AetherionCore.aetherion_core.api.viewport.PortalShape;
import com.NiceMan9018.AetherionCore.aetherion_core.api.viewport.SecondaryLevelFeed;
import com.NiceMan9018.AetherionCore.aetherion_core.api.viewport.ViewportDescriptor;
import com.NiceMan9018.AetherionCore.aetherion_core.portal.SecondaryWorldRenderer;
import com.NiceMan9018.AetherionCore.aetherion_core.portal.WorldParticles;
import com.NiceMan9018.AetherionCore.aetherion_core.world.camera.VirtualCamera;
import com.NiceMan9018.AetherionCore.aetherion_core.world.secondary.DetachedLevelRenderer;
import com.NiceMan9018.AetherionCore.aetherion_core.world.secondary.SecondaryChunkIngest;
import com.NiceMan9018.AetherionCore.aetherion_core.world.secondary.SecondaryLevelFactory;
import java.util.ArrayList;
import java.util.List;
import javax.annotation.Nullable;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.phys.Vec3;

/**
 * Everything one rendered world owns. The primary context wraps {@code Minecraft.level}; a
 * secondary context owns its own {@link ClientLevel}, chunk storage, light engine, dirty-section
 * tracker, virtual camera and per-frame state, plus (once first seen) its own terrain renderer,
 * lightmap and fog in {@link SecondaryWorldRenderer}. Render thread only.
 */
public final class RenderWorldContext {
    private final WorldRole role;
    private final ClientLevel level;
    private final WorldStateSnapshot state = new WorldStateSnapshot();

    // Secondary only.
    @Nullable
    private final SecondaryLevelFeed feed;
    @Nullable
    private final SecondaryChunkIngest ingest;
    @Nullable
    private final DetachedLevelRenderer detachedRenderer;
    private final SectionDirtyTracker dirty;
    private final VirtualCamera camera = new VirtualCamera();
    final List<WorldContextManager.Handle> viewports = new ArrayList<>(1);
    @Nullable
    private ChunkPos focus;
    @Nullable
    private SecondaryWorldRenderer portalRenderer;

    private RenderWorldContext(WorldRole role, ClientLevel level, @Nullable SecondaryLevelFeed feed,
                               @Nullable SecondaryChunkIngest ingest, @Nullable DetachedLevelRenderer detachedRenderer,
                               SectionDirtyTracker dirty) {
        this.role = role;
        this.level = level;
        this.feed = feed;
        this.ingest = ingest;
        this.detachedRenderer = detachedRenderer;
        this.dirty = dirty;
    }

    static RenderWorldContext primary(ClientLevel level) {
        return new RenderWorldContext(WorldRole.PRIMARY, level, null, null, null, new SectionDirtyTracker());
    }

    static RenderWorldContext secondary(Minecraft minecraft, ViewportDescriptor descriptor, SecondaryLevelFeed feed) {
        SectionDirtyTracker dirty = new SectionDirtyTracker();
        DetachedLevelRenderer renderer = new DetachedLevelRenderer(minecraft, dirty);
        int radius = descriptor.renderDistance();
        ClientLevel level = SecondaryLevelFactory.create(minecraft, descriptor.targetDimension(), feed.spec(), radius, renderer);
        renderer.setParticles(new WorldParticles(level));
        SecondaryChunkIngest ingest = new SecondaryChunkIngest(level, radius);
        return new RenderWorldContext(WorldRole.SECONDARY, level, feed, ingest, renderer, dirty);
    }

    /** The world the player has just left, as a secondary one: its chunks and particles stay. */
    static RenderWorldContext resumed(Minecraft minecraft, ViewportDescriptor descriptor, SecondaryLevelFeed feed, ClientLevel level,
                                      WorldParticles particles) {
        SectionDirtyTracker dirty = new SectionDirtyTracker();
        DetachedLevelRenderer renderer = new DetachedLevelRenderer(minecraft, dirty);
        ((com.NiceMan9018.AetherionCore.aetherion_core.mixin.accessor.ClientLevelAccessor) level).aetherion$setLevelRenderer(renderer);
        renderer.setParticles(particles);
        return new RenderWorldContext(WorldRole.SECONDARY, level, feed, new SecondaryChunkIngest(level, descriptor.renderDistance()), renderer, dirty);
    }

    public WorldRole role() {
        return role;
    }

    public ClientLevel level() {
        return level;
    }

    public WorldStateSnapshot state() {
        return state;
    }

    public SectionDirtyTracker dirtySections() {
        return dirty;
    }

    public VirtualCamera camera() {
        return camera;
    }

    @Nullable
    public SecondaryLevelFeed feed() {
        return feed;
    }

    @Nullable
    public SecondaryChunkIngest ingest() {
        return ingest;
    }

    @Nullable
    public DetachedLevelRenderer detachedRenderer() {
        return detachedRenderer;
    }

    public int viewportCount() {
        return viewports.size();
    }

    @Nullable
    public ChunkPos focus() {
        return focus;
    }

    /** Secondary only: draws this world through its portal; created on the first frame it is visible. */
    @Nullable
    public SecondaryWorldRenderer portalRenderer() {
        return portalRenderer;
    }

    public void setPortalRenderer(@Nullable SecondaryWorldRenderer renderer) {
        portalRenderer = renderer;
    }

    /** Descriptor of the steering viewport, or null when none is open. */
    @Nullable
    public ViewportDescriptor steeringDescriptor() {
        WorldContextManager.Handle handle = steeringViewport();
        return handle == null ? null : handle.descriptor();
    }

    /** Where this world and the player's meet, in the player's; null when no viewport is open. */
    @Nullable
    public PortalShape.Rect opening() {
        WorldContextManager.Handle handle = steeringViewport();
        return handle == null ? null : handle.opening();
    }

    /** How much of their light the two worlds give each other there, 0 to 1. */
    public float exchange() {
        WorldContextManager.Handle handle = steeringViewport();
        return handle == null ? 0.0F : handle.exchange();
    }

    /** How much of the opening this world shows in, 0 to 1. */
    public float reveal() {
        WorldContextManager.Handle handle = steeringViewport();
        return handle == null ? 1.0F : handle.reveal();
    }

    /** The colour the opening shines in, 0 for none. */
    public int glow() {
        WorldContextManager.Handle handle = steeringViewport();
        return handle == null ? 0 : handle.glow();
    }

    /** The viewport that steers this world's camera and chunk focus: the most recently placed one. */
    @Nullable
    WorldContextManager.Handle steeringViewport() {
        return viewports.isEmpty() ? null : viewports.getLast();
    }

    /** Carries the player's camera through the steering viewport's portal. */
    public void updateCamera(Camera viewer) {
        WorldContextManager.Handle handle = steeringViewport();
        if (handle != null) {
            ViewportDescriptor d = handle.descriptor();
            camera.update(viewer.getPosition(), viewer.rotation(), d.shape(), d.transform());
        }
    }

    /**
     * Where in this world the player's view of it begins: just behind the portal's far end, the point nearest to the eye.
     * The virtual camera itself is on the other side of that, often inside a hill or under water. With the camera
     * through the portal, it is the camera.
     */
    public Vec3 viewStart(Vec3 eye) {
        ViewportDescriptor descriptor = steeringDescriptor();
        if (descriptor == null || descriptor.shape() instanceof PortalShape.Around) {
            return camera.position();
        }
        var into = camera.clipPlane();
        return WorldParticles.exitPoint(descriptor, eye).add(into.x * INSIDE, into.y * INSIDE, into.z * INSIDE);
    }

    /** Behind the exit, but still in the block it is in. */
    private static final double INSIDE = 0.45;

    /** Moves chunk storage and tells the feed when the virtual camera enters a new chunk. */
    void refocus(boolean force) {
        WorldContextManager.Handle handle = steeringViewport();
        if (handle == null || ingest == null || feed == null) {
            return;
        }
        ChunkPos now = new ChunkPos(net.minecraft.core.BlockPos.containing(camera.position()));
        int radius = handle.descriptor().renderDistance();
        if (force || !now.equals(focus)) {
            focus = now;
            ingest.setFocus(now, radius);
            feed.updateFocus(now, radius);
        }
    }
}
