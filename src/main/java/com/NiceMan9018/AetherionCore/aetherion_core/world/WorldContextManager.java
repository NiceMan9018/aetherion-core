package com.NiceMan9018.AetherionCore.aetherion_core.world;

import net.minecraft.core.SectionPos;
import net.minecraft.client.player.LocalPlayer;
import com.NiceMan9018.AetherionCore.aetherion_core.chunk.TerrainRenderer;
import com.NiceMan9018.AetherionCore.aetherion_core.mixin.accessor.EntityAccessor;
import com.NiceMan9018.AetherionCore.aetherion_core.mixin.accessor.LivingEntityAccessor;
import com.NiceMan9018.AetherionCore.aetherion_core.mixin.accessor.PlayerAccessor;
import com.NiceMan9018.AetherionCore.aetherion_core.mixin.accessor.AbstractClientPlayerAccessor;
import com.NiceMan9018.AetherionCore.aetherion_core.mixin.accessor.ClientLevelAccessor;
import com.NiceMan9018.AetherionCore.aetherion_core.mixin.accessor.ClientPacketListenerAccessor;
import com.NiceMan9018.AetherionCore.aetherion_core.world.secondary.SecondaryLevelMarker;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.core.Holder;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.dimension.DimensionType;
import net.neoforged.neoforge.event.level.LevelEvent;
import com.NiceMan9018.AetherionCore.aetherion_core.api.event.SecondaryLevelEvent;
import com.NiceMan9018.AetherionCore.aetherion_core.api.viewport.PortalShape;
import com.NiceMan9018.AetherionCore.aetherion_core.api.viewport.PortalTransform;
import com.NiceMan9018.AetherionCore.aetherion_core.api.viewport.SecondaryLevelFeed;
import com.NiceMan9018.AetherionCore.aetherion_core.api.viewport.ViewportDescriptor;
import com.NiceMan9018.AetherionCore.aetherion_core.api.viewport.ViewportHandle;
import com.NiceMan9018.AetherionCore.aetherion_core.api.viewport.ViewportRegistry;
import com.NiceMan9018.AetherionCore.aetherion_core.core.RenderThread;
import com.NiceMan9018.AetherionCore.aetherion_core.portal.PortalRenderer;
import com.mojang.logging.LogUtils;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.TimeUnit;
import javax.annotation.Nullable;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.ReceivingLevelScreen;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.NeoForge;
import org.slf4j.Logger;

/**
 * Owns the primary context and every secondary context. One secondary context per feed,
 * shared by all viewports opened with it and torn down with the last one. A dimension can be held more
 * than once, by several feeds: a level keeps its chunks in one square window, so places far apart in
 * one dimension need a level each.
 *
 * <p>Dormancy: {@link #secondaryActive()} is a plain static read on the render thread. Every hook
 * returns immediately while it is false, and no secondary level, renderer or queue exists.
 */
public final class WorldContextManager implements ViewportRegistry {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final WorldContextManager INSTANCE = new WorldContextManager();
    /** Feed data applied per client tick; the rest waits, like vanilla's packet budget. */
    private static final long INGEST_BUDGET_NANOS = TimeUnit.MILLISECONDS.toNanos(3);

    private static boolean secondaryActive;

    @Nullable
    private RenderWorldContext primary;
    private final List<Leftovers> leftovers = new ArrayList<>(2);
    @Nullable
    private Parked parked;
    private static final int PARKED_TICKS = 100;
    /** Worlds just left that went on as the view back (Gateways' self-test). */
    public static int resumed;
    private static final int LEFTOVER_TICKS = 60;
    /** Fast dimension swaps so far (self-test). */
    public static int promotions;
    private final List<RenderWorldContext> secondaries = new ArrayList<>();

    private WorldContextManager() {
    }

    public static WorldContextManager get() {
        return INSTANCE;
    }

    public static boolean secondaryActive() {
        return secondaryActive;
    }

    @Override
    public boolean isDormant() {
        return !secondaryActive;
    }

    @Nullable
    public RenderWorldContext primary() {
        return primary;
    }

    public Collection<RenderWorldContext> secondaries() {
        return Collections.unmodifiableCollection(secondaries);
    }

    // ------------------------------------------------------------------ registry

    @Override
    public ViewportHandle register(ViewportDescriptor descriptor, SecondaryLevelFeed feed) {
        RenderThread.check();
        Objects.requireNonNull(descriptor, "descriptor");
        Objects.requireNonNull(feed, "feed");
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.level == null) {
            throw new IllegalStateException("Cannot open a viewport without a loaded world");
        }
        syncPrimary(minecraft);

        RenderWorldContext context = null;
        for (RenderWorldContext candidate : secondaries) {
            if (candidate.feed() == feed) {
                context = candidate;
            }
        }
        boolean created = false;
        boolean resume = false;
        if (context == null) {
            PortalRenderer.ensureStencil(minecraft);
            resume = parked != null && parked.shows(minecraft, descriptor, feed);
            context = resume ? unpark(minecraft, descriptor, feed) : RenderWorldContext.secondary(minecraft, descriptor, feed);
            secondaries.add(context);
            secondaryActive = true;
            created = true;
        } else if (context.level().dimension() != descriptor.targetDimension()) {
            throw new IllegalStateException("This feed already serves " + context.level().dimension().location()
                    + ", not " + descriptor.targetDimension().location());
        }

        Handle handle = new Handle(context, descriptor);
        handle.resumed = resume;
        context.viewports.add(handle);
        context.updateCamera(minecraft.gameRenderer.getMainCamera());

        if (created) {
            NeoForge.EVENT_BUS.post(new SecondaryLevelEvent.Load(context.level()));
            feed.attach(Objects.requireNonNull(context.ingest()));
            LOGGER.info("Opened secondary world {}{}", descriptor.targetDimension().location(),
                    resume ? " with the " + context.level().getChunkSource().getLoadedChunksCount() + " chunks it had when the player left it" : "");
        }
        context.refocus(true);
        return handle;
    }

    private void release(Handle handle) {
        RenderWorldContext context = handle.context;
        context.viewports.remove(handle);
        if (context.viewports.isEmpty()) {
            teardown(context);
        } else {
            context.refocus(true);
        }
    }

    private void teardown(RenderWorldContext context) {
        teardown(context, true);
    }

    /**
     * Fast dimension swap, from the respawn packet handler: if {@code dimension} is held as a
     * secondary world whose feed allows it, that level is handed over as the player's new world
     * (its secondary role ends, the level and its chunks stay) and returned; otherwise null and
     * vanilla builds a new level as usual.
     */
    @Nullable
    public ClientLevel promote(ClientPacketListener listener, ResourceKey<Level> dimension, Holder<DimensionType> type,
                               int chunkRadius, int simulationDistance, LevelRenderer renderer) {
        RenderThread.check();
        // Of several, the one behind the portal the player stands at: that is the one they went through.
        Vec3 eye = Minecraft.getInstance().gameRenderer.getMainCamera().getPosition();
        RenderWorldContext context = null;
        double nearest = Double.MAX_VALUE;
        for (RenderWorldContext candidate : secondaries) {
            ViewportDescriptor descriptor = candidate.steeringDescriptor();
            if (candidate.level().dimension() != dimension || descriptor == null || !candidate.feed().promotable()
                    || !candidate.level().dimensionTypeRegistration().unwrapKey().equals(type.unwrapKey())) {
                continue;
            }
            double distance = descriptor.shape().center().distanceToSqr(eye);
            if (context == null || distance < nearest) {
                context = candidate;
                nearest = distance;
            }
        }
        return context == null ? null : promote(context, listener, chunkRadius, simulationDistance, renderer);
    }

    private ClientLevel promote(RenderWorldContext context, ClientPacketListener listener, int chunkRadius, int simulationDistance, LevelRenderer renderer) {
        ResourceKey<Level> dimension = context.level().dimension();
        try {
            context.ingest().drain(Long.MAX_VALUE / 2); // all of it: what has been sent once is not sent again
        } catch (RuntimeException e) {
            LOGGER.warn("Applying queued data of {} before promoting it failed", dimension.location(), e);
        }
        arrivalStarted = System.nanoTime();
        arriving = arrival(context);
        leaving = Minecraft.getInstance().player;
        dropParked();
        if (arriving != null && leaving != null) {
            parked = new Parked(leaving.clientLevel);
        }
        if (context.portalRenderer() != null) {
            TerrainRenderer terrain = context.portalRenderer().releaseTerrain();
            if (terrain != null) {
                TerrainRenderer.handOver(terrain);
            }
        }
        arrivingParticles = context.detachedRenderer().particles();
        context.feed().promoted();
        teardown(context, false);
        ClientLevel level = context.level();
        List<Entity> streamed = new ArrayList<>();
        level.entitiesForRendering().forEach(streamed::add);
        leftovers.add(new Leftovers(level, streamed));
        ((SecondaryLevelMarker) level).aetherion$setSecondary(false);
        ((ClientLevelAccessor) level).aetherion$setLevelRenderer(renderer);
        ((ClientPacketListenerAccessor) listener).aetherion$setLevelData(level.getLevelData());
        level.getChunkSource().updateViewRadius(chunkRadius);
        level.setServerSimulationDistance(simulationDistance);
        // Its construction as a secondary was hidden from other mods; announce it as a world now.
        NeoForge.EVENT_BUS.post(new LevelEvent.Load(level));
        promotions++;
        LOGGER.info("Promoted secondary world {} to the player's world ({} chunks kept)", dimension.location(),
                level.getChunkSource().getLoadedChunksCount());
        return level;
    }

    /** True while the player is being moved within one dimension: sounds go on. */
    private boolean within;

    public boolean arrivingWithin() {
        return within;
    }

    /** {@link ViewportHandle#enter}. */
    private boolean enter(RenderWorldContext context) {
        Minecraft minecraft = Minecraft.getInstance();
        LocalPlayer player = minecraft.player;
        ClientLevel from = minecraft.level;
        if (player == null || from == null || player.level() != from || from.dimension() != context.level().dimension()
                || !context.feed().promotable() || arrival(context) == null) {
            return false;
        }
        ClientPacketListener listener = player.connection;
        ClientPacketListenerAccessor access = (ClientPacketListenerAccessor) listener;
        ClientLevel to = promote(context, listener, access.aetherion$serverChunkRadius(), access.aetherion$serverSimulationDistance(), minecraft.levelRenderer);
        Arrival arrival = arriving;
        within = true;
        try {
            ((ClientLevelAccessor) to).aetherion$mapData().putAll(((ClientLevelAccessor) from).aetherion$mapData());
            to.getLevelData().setDifficulty(from.getLevelData().getDifficulty());
            to.getLevelData().setDifficultyLocked(from.getLevelData().isDifficultyLocked());
            access.aetherion$setLevel(to);
            // Whatever they ride comes after them as the server says; here it would only stand in the way of the view back.
            List<Entity> ridden = player.getRootVehicle().getSelfAndPassengers().toList();
            minecraft.setLevel(to, ReceivingLevelScreen.Reason.OTHER);
            for (Entity gone : ridden) {
                from.removeEntity(gone.getId(), Entity.RemovalReason.CHANGED_DIMENSION);
            }
            ((SecondaryLevelMarker) from).aetherion$setSecondary(true); // silent from now on
            player.revive();
            ((EntityAccessor) player).aetherion$setLevel(to);
            ((AbstractClientPlayerAccessor) player).aetherion$setClientLevel(to);
            if (arrival != null) {
                place(player, player, arrival);
            }
            to.addEntity(player);
            minecraft.cameraEntity = player;
            minecraft.crosshairPickEntity = null;
            minecraft.hitResult = null;
        } finally {
            within = false;
            arriving = null;
            leaving = null;
        }
        if (arrivingParticles != null) {
            arrivingParticles.handOver();
            arrivingParticles = null;
        }
        minecraft.gameRenderer.lightTexture().tick();
        seamlessArrivals++;
        LOGGER.info("Arrived elsewhere in {} without a reload, {} ms", to.dimension().location(), (System.nanoTime() - arrivalStarted) / 1_000_000);
        return true;
    }

    /** Farther from the portal than this, the player did not come through it. */
    private static final double THROUGH_PORTAL = 16.0;

    /** The player on the other side of the portal they are walking through, until the server says where exactly. */
    private record Arrival(ClientLevel level, Vec3 position, Vec3 oldPosition, float yaw, float oldYaw, float pitch, float oldPitch,
                           Vec3 motion, float turn) {
    }

    @Nullable
    private Arrival arriving;
    private long arrivalStarted;
    /** Ticks without any portal until its GL objects go, after a crossing. */
    private int releaseIn;
    private static final int RELEASE_TICKS = 100;
    private static final long JUST_ARRIVED_NANOS = 2_000_000_000L;

    /** The player walked into this world a moment ago: what can wait does. */
    public boolean justArrived() {
        return arrivalStarted != 0L && System.nanoTime() - arrivalStarted < JUST_ARRIVED_NANOS;
    }
    @Nullable
    private com.NiceMan9018.AetherionCore.aetherion_core.portal.WorldParticles arrivingParticles;
    /** The player object the respawn replaces. */
    @Nullable
    private LocalPlayer leaving;
    /** Dimension changes without a loading screen (Gateways' self-test). */
    public static int seamlessArrivals;

    @Nullable
    private static Arrival arrival(RenderWorldContext context) {
        LocalPlayer player = Minecraft.getInstance().player;
        ViewportDescriptor descriptor = context.steeringDescriptor();
        if (player == null || !player.isAlive() || descriptor == null
                || descriptor.shape().center().distanceToSqr(player.getEyePosition()) > THROUGH_PORTAL * THROUGH_PORTAL) {
            return null;
        }
        Vec3 position = descriptor.transform().applyToPosition(player.position());
        if (!context.level().getChunkSource().hasChunk(SectionPos.blockToSectionCoord(position.x), SectionPos.blockToSectionCoord(position.z))) {
            return null; // nothing to show yet: vanilla's loading screen after all
        }
        Vec3 ahead = descriptor.transform().applyToDirection(Vec3.directionFromRotation(0.0F, player.getYRot()));
        float yaw = (float) Math.toDegrees(Math.atan2(-ahead.x, ahead.z));
        return new Arrival(context.level(), position, descriptor.transform().applyToPosition(new Vec3(player.xo, player.yo, player.zo)),
                yaw, yaw + player.yRotO - player.getYRot(), player.getXRot(), player.xRotO,
                descriptor.transform().applyToDirection(player.getDeltaMovement()), yaw - player.getYRot());
    }

    /**
     * True while the player is being moved into this world, which was a secondary one, by walking through its
     * portal, with the chunks they arrive in there: then no loading screen is needed.
     */
    public boolean arriving(ClientLevel level) {
        return arriving != null && arriving.level == level;
    }

    /** End of the respawn packet. The position follows in one of its own, perhaps not before the next frame. */
    public void arrived() {
        Arrival arrival = arriving;
        arriving = null;
        LocalPlayer before = leaving;
        leaving = null;
        if (arrivingParticles != null) {
            arrivingParticles.handOver(); // what hung in the air there still does
            arrivingParticles = null;
        }
        if (parked != null && before != null && parked.level == before.level()) {
            ((SecondaryLevelMarker) parked.level).aetherion$setSecondary(true); // silent from now on
            for (Entity gone : before.getRootVehicle().getSelfAndPassengers().toList()) {
                parked.level.removeEntity(gone.getId(), Entity.RemovalReason.CHANGED_DIMENSION);
            }
        }
        Minecraft minecraft = Minecraft.getInstance();
        LocalPlayer player = minecraft.player;
        if (arrival == null || player == null || player.level() != arrival.level) {
            return;
        }
        place(before == null ? player : before, player, arrival);
        if (before != null) {
            keepOnScreen(before, player);
        }
        minecraft.gameRenderer.lightTexture().tick(); // this world's light from the first frame on
        seamlessArrivals++;
        LOGGER.info("Arrived in {} without a loading screen, {} ms", arrival.level.dimension().location(),
                (System.nanoTime() - arrivalStarted) / 1_000_000);
    }

    /** @param from the player object from before, or the same one */
    private static void place(LocalPlayer from, LocalPlayer player, Arrival arrival) {
        // The hand trails behind the view, and the body behind the head: all of them turn with the portal.
        float handYaw = from.yBob + arrival.turn;
        float handYawOld = from.yBobO + arrival.turn;
        float body = from.yBodyRot + arrival.turn;
        float bodyOld = from.yBodyRotO + arrival.turn;
        float headOld = from.yHeadRotO + arrival.turn;
        Vec3 cloak = new Vec3(from.xCloak, from.yCloak, from.zCloak).subtract(from.position()).yRot(-arrival.turn * Mth.DEG_TO_RAD);
        Vec3 cloakOld = new Vec3(from.xCloakO, from.yCloakO, from.zCloakO).subtract(from.position()).yRot(-arrival.turn * Mth.DEG_TO_RAD);
        player.moveTo(arrival.position.x, arrival.position.y, arrival.position.z, arrival.yaw, arrival.pitch);
        player.setYHeadRot(arrival.yaw);
        player.setOldPosAndRot();
        // Still between the same two ticks: without this the first frame would skip ahead by up to a step.
        player.xo = player.xOld = arrival.oldPosition.x;
        player.yo = player.yOld = arrival.oldPosition.y;
        player.zo = player.zOld = arrival.oldPosition.z;
        player.yRotO = arrival.oldYaw;
        player.xRotO = arrival.oldPitch;
        player.setDeltaMovement(arrival.motion);
        player.yBob = handYaw;
        player.yBobO = handYawOld;
        player.xBob = from.xBob;
        player.xBobO = from.xBobO;
        player.yBodyRot = body;
        player.yBodyRotO = bodyOld;
        player.yHeadRotO = headOld;
        player.xCloak = player.getX() + cloak.x;
        player.yCloak = player.getY() + cloak.y;
        player.zCloak = player.getZ() + cloak.z;
        player.xCloakO = player.getX() + cloakOld.x;
        player.yCloakO = player.getY() + cloakOld.y;
        player.zCloakO = player.getZ() + cloakOld.z;
    }

    /**
     * What the screen shows of the player and a respawn resets. The server sends it all again, but perhaps
     * after the first frame: the hotbar would be empty for a moment, and the hand would dip. The sway of walking
     * moves the whole picture and starts at nothing in a new player, so the view and the hand would jerk.
     */
    private static void keepOnScreen(LocalPlayer from, LocalPlayer to) {
        to.walkDist = from.walkDist;
        to.walkDistO = from.walkDistO;
        to.bob = from.bob;
        to.oBob = from.oBob;
        to.input = from.input; // the keys held: without, someone sneaking would take a step at full speed
        to.tickCount = from.tickCount;
        to.setPose(from.getPose());
        to.setOnGround(from.onGround()); // in the air the next step would be a short one
        // No accessors needed: position = P - S, then old speed, then a step of S.
        float speed = from.walkAnimation.speed();
        to.walkAnimation.setSpeed(0.0F);
        to.walkAnimation.update(from.walkAnimation.position() - speed, 1.0F);
        to.walkAnimation.setSpeed(from.walkAnimation.speed(0.0F));
        to.walkAnimation.update(speed, 1.0F);
        to.swinging = from.swinging;
        to.swingingArm = from.swingingArm;
        to.swingTime = from.swingTime;
        to.attackAnim = from.attackAnim;
        to.oAttackAnim = from.oAttackAnim;
        to.hurtTime = from.hurtTime;
        to.hurtDuration = from.hurtDuration;
        to.setHealth(from.getHealth());
        to.getAbilities().flying = from.getAbilities().flying && to.getAbilities().mayfly;
        to.getAbilities().setFlyingSpeed(from.getAbilities().getFlyingSpeed());
        to.getAbilities().setWalkingSpeed(from.getAbilities().getWalkingSpeed());
        to.getInventory().replaceWith(from.getInventory());
        to.getFoodData().setFoodLevel(from.getFoodData().getFoodLevel());
        to.getFoodData().setSaturation(from.getFoodData().getSaturationLevel());
        to.setExperienceValues(from.experienceProgress, from.totalExperience, from.experienceLevel);
        ((LivingEntityAccessor) to).aetherion$setAttackStrengthTicker(((LivingEntityAccessor) from).aetherion$getAttackStrengthTicker());
        // Without, the item in the hand counts as just taken up: the cooldown starts again and the hand goes down.
        ((PlayerAccessor) to).aetherion$setLastItemInMainHand(((PlayerAccessor) from).aetherion$getLastItemInMainHand());
    }

    private void teardown(RenderWorldContext context, boolean closeLevel) {
        secondaries.remove(context);
        secondaryActive = !secondaries.isEmpty();
        for (Handle handle : List.copyOf(context.viewports)) {
            handle.open = false;
        }
        context.viewports.clear();
        try {
            if (context.feed() != null) {
                context.feed().detach();
            }
        } catch (RuntimeException e) {
            LOGGER.error("Feed for {} failed to detach", context.level().dimension().location(), e);
        }
        if (context.ingest() != null) {
            context.ingest().close();
        }
        NeoForge.EVENT_BUS.post(new SecondaryLevelEvent.Unload(context.level()));
        if (context.portalRenderer() != null) {
            try {
                context.portalRenderer().close();
            } catch (RuntimeException e) {
                LOGGER.warn("Freeing the renderer of {} failed", context.level().dimension().location(), e);
            }
            context.setPortalRenderer(null);
        }
        if (secondaries.isEmpty()) {
            if (closeLevel) {
                PortalRenderer.releaseProgram();
                releaseIn = 0;
            } else {
                PortalRenderer.forgetPictures();
                releaseIn = RELEASE_TICKS; // the view back is about to open
            }
        }
        if (context.detachedRenderer() != null) {
            context.detachedRenderer().close();
        }
        if (!closeLevel) {
            return;
        }
        try {
            context.level().close();
        } catch (Exception e) {
            LOGGER.warn("Closing secondary level {} failed", context.level().dimension().location(), e);
        }
        LOGGER.info("Closed secondary world {}", context.level().dimension().location());
    }

    /** Closes every secondary world, e.g. on disconnect. */
    public void closeAll() {
        RenderThread.check();
        for (RenderWorldContext context : new ArrayList<>(secondaries)) {
            teardown(context);
        }
        dropParked();
    }

    // ------------------------------------------------------------------ the world just left

    /**
     * The world the player has just left through a portal, with its chunks, entities and meshes, until the view back
     * opens and takes it over ({@link #register}). Nothing ticks or draws it meanwhile.
     */
    private static final class Parked {
        final ClientLevel level;
        final com.NiceMan9018.AetherionCore.aetherion_core.portal.WorldParticles particles;
        @Nullable
        TerrainRenderer terrain;
        int ticks = PARKED_TICKS;

        Parked(ClientLevel level) {
            this.level = level;
            particles = com.NiceMan9018.AetherionCore.aetherion_core.portal.WorldParticles.ofWorldLeft(level);
        }

        /** The same dimension, and the place the portal shows is in it. */
        boolean shows(Minecraft minecraft, ViewportDescriptor descriptor, SecondaryLevelFeed feed) {
            if (!feed.promotable() || level.dimension() != descriptor.targetDimension() || minecraft.player == null) {
                return false;
            }
            Vec3 eye = descriptor.transform().applyToPosition(minecraft.player.getEyePosition());
            return level.getChunkSource().hasChunk(SectionPos.blockToSectionCoord(eye.x), SectionPos.blockToSectionCoord(eye.z));
        }
    }

    /** From {@code LevelRendererMixin}, instead of closing it. @return whether it was taken */
    public boolean parkTerrain(TerrainRenderer terrain) {
        if (parked == null || parked.terrain != null || !terrain.draws(parked.level)) {
            return false;
        }
        terrain.leavePrimary();
        parked.terrain = terrain;
        return true;
    }

    /** The new world's block ids or lighting differ, so the old meshes are of no use. */
    public void dropParkedTerrain() {
        if (parked != null && parked.terrain != null) {
            parked.terrain.close();
            parked.terrain = null;
        }
    }

    private void dropParked() {
        if (parked == null) {
            return;
        }
        dropParkedTerrain();
        try {
            parked.level.close();
        } catch (Exception e) {
            LOGGER.warn("Closing the world just left failed", e);
        }
        parked = null;
    }

    private RenderWorldContext unpark(Minecraft minecraft, ViewportDescriptor descriptor, SecondaryLevelFeed feed) {
        Parked from = Objects.requireNonNull(parked);
        parked = null;
        RenderWorldContext context = RenderWorldContext.resumed(minecraft, descriptor, feed, from.level, from.particles);
        if (from.terrain != null) {
            from.terrain.becomeSecondary(context.detachedRenderer());
            context.setPortalRenderer(new com.NiceMan9018.AetherionCore.aetherion_core.portal.SecondaryWorldRenderer(minecraft, context, from.terrain));
        }
        List<Entity> entities = new ArrayList<>();
        from.level.entitiesForRendering().forEach(entities::add);
        leftovers.add(new Leftovers(from.level, entities));
        resumed++;
        return context;
    }

    // ------------------------------------------------------------------ per tick / frame

    /** Keeps the primary context on whatever {@code Minecraft.level} currently is. */
    public void syncPrimary(Minecraft minecraft) {
        if (ContextScope.isActive()) {
            return;
        }
        ClientLevel level = minecraft.level;
        if (level == null) {
            primary = null;
            if (secondaryActive || parked != null) {
                closeAll();
            }
        } else if (primary == null || primary.level() != level) {
            primary = RenderWorldContext.primary(level);
        }
    }

    /**
     * Entities a promoted world was streamed with stay until the server's own tracker sends them again
     * ({@link #keepStreamed}), so they neither blink out on arrival nor start over in another pose. The ones it does not send, out of
     * tracking range or gone meanwhile, are nobody's to remove, so they go after a while.
     */
    private static final class Leftovers {
        final ClientLevel level;
        final List<Entity> entities;
        int ticks = LEFTOVER_TICKS;

        Leftovers(ClientLevel level, List<Entity> entities) {
            this.level = level;
            this.entities = entities;
        }
    }

    /** From {@code ClientLevelMixin}. @return true when the entity is there already and {@code sent} must not replace it */
    public boolean keepStreamed(ClientLevel level, Entity sent) {
        Leftovers kept = null;
        for (Leftovers candidate : leftovers) {
            if (candidate.level == level) {
                kept = candidate;
            }
        }
        if (kept == null) {
            return false;
        }
        Entity here = level.getEntity(sent.getId());
        if (here == null || here.isRemoved() || here.getType() != sent.getType() || !here.getUUID().equals(sent.getUUID())
                || !kept.entities.remove(here)) {
            return false;
        }
        // The base of the relative moves that follow is the place just sent.
        here.syncPacketPositionCodec(sent.getX(), sent.getY(), sent.getZ());
        here.lerpTo(sent.getX(), sent.getY(), sent.getZ(), sent.getYRot(), sent.getXRot(), 3);
        here.lerpHeadTo(sent.getYHeadRot(), 3);
        here.setDeltaMovement(sent.getDeltaMovement());
        return true;
    }

    private void tickLeftovers() {
        if (Minecraft.getInstance().isPaused()) {
            return;
        }
        if (parked != null && --parked.ticks <= 0) {
            dropParked(); // no view back
        }
        leftovers.removeIf(this::finished);
    }

    private boolean finished(Leftovers left) {
        boolean shown = Minecraft.getInstance().level == left.level;
        for (RenderWorldContext context : secondaries) {
            shown |= context.level() == left.level;
        }
        if (shown && --left.ticks > 0) {
            return false;
        }
        if (shown) {
            for (Entity entity : left.entities) {
                if (left.level.getEntity(entity.getId()) == entity) {
                    left.level.removeEntity(entity.getId(), Entity.RemovalReason.DISCARDED);
                }
            }
        }
        return true;
    }

    /** Start of client tick: apply queued feed data, let feeds tick, follow the camera. */
    public void preTick() {
        tickLeftovers();
        if (!secondaryActive) {
            if (releaseIn > 0 && --releaseIn == 0) {
                PortalRenderer.releaseProgram();
            }
            return;
        }
        long budget = INGEST_BUDGET_NANOS / secondaries.size();
        for (RenderWorldContext context : new ArrayList<>(secondaries)) {
            guard(context, "feed", () -> {
                context.ingest().drain(budget);
                context.feed().clientTick();
                context.refocus(false);
            });
        }
    }

    /** End of client tick: advance secondary time and tick block entities, like vanilla does for the primary. */
    public void postTick(Minecraft minecraft) {
        if (!secondaryActive || minecraft.isPaused()) {
            return;
        }
        for (RenderWorldContext context : new ArrayList<>(secondaries)) {
            guard(context, "tick", () -> {
                try (ContextScope ignored = ContextScope.enter(context)) {
                    context.level().tickEntities();
                    context.level().tick(() -> true);
                    context.detachedRenderer().tick();
                    context.detachedRenderer().particles().tick(minecraft, context);
                }
            });
        }
    }

    /** Start of frame: per-world state for the shader pipeline, virtual cameras, light updates. */
    public void beginFrame(Minecraft minecraft, float partialTick) {
        if (!secondaryActive) {
            return;
        }
        Camera camera = minecraft.gameRenderer.getMainCamera();
        if (primary != null) {
            primary.state().capture(primary.level(), partialTick, camera.getPosition(), camera.getFluidInCamera());
        }
        for (RenderWorldContext context : new ArrayList<>(secondaries)) {
            guard(context, "frame", () -> {
                context.updateCamera(camera);
                context.state().capture(context.level(), partialTick, context.camera().position(),
                        WorldStateSnapshot.mediumAt(context.level(), context.viewStart(camera.getPosition())));
                context.level().pollLightUpdates();
                context.level().getChunkSource().getLightEngine().runLightUpdates();
            });
        }
    }

    /** A secondary world that throws is closed and logged instead of crashing the game. */
    private void guard(RenderWorldContext context, String stage, Runnable work) {
        try {
            work.run();
        } catch (RuntimeException e) {
            LOGGER.error("Secondary world {} failed during {}; closing it", context.level().dimension().location(), stage, e);
            if (secondaries.contains(context)) {
                teardown(context);
            }
        }
    }

    // ------------------------------------------------------------------ handle

    /** Package-private so {@link RenderWorldContext} can read the steering descriptor. */
    final class Handle implements ViewportHandle {
        private final RenderWorldContext context;
        private ViewportDescriptor descriptor;
        private boolean open = true;
        private boolean resumed;
        /** Where the worlds meet; null: the portal's shape. */
        @Nullable
        private PortalShape.Rect opening;
        private boolean shown = true;
        private long shownSince = System.nanoTime();
        private float reveal = 1.0F;
        private int glow;

        private Handle(RenderWorldContext context, ViewportDescriptor descriptor) {
            this.context = context;
            this.descriptor = descriptor;
        }

        @Override
        public ViewportDescriptor descriptor() {
            return descriptor;
        }

        @Override
        public void update(PortalShape shape, PortalTransform transform) {
            RenderThread.check();
            if (!open) {
                throw new IllegalStateException("Viewport is closed");
            }
            descriptor = descriptor.withPlacement(shape, transform);
            // The most recently moved viewport steers the shared camera/focus.
            context.viewports.remove(this);
            context.viewports.add(this);
            context.updateCamera(Minecraft.getInstance().gameRenderer.getMainCamera());
            context.refocus(false);
        }

        @Override
        public void opening(PortalShape.Rect opening, boolean shown) {
            if (shown && !this.shown) {
                shownSince = System.nanoTime();
            }
            this.opening = opening;
            this.shown = shown;
        }

        @Override
        public void reveal(float open) {
            reveal = net.minecraft.util.Mth.clamp(open, 0.0F, 1.0F);
        }

        /** 1 while the camera is through the portal: there is no edge to see then. */
        float reveal() {
            return descriptor.shape() instanceof PortalShape.Around ? 1.0F : reveal;
        }

        @Override
        public boolean isBuilt() {
            var renderer = context.portalRenderer();
            return open && renderer != null && renderer.terrain() != null && renderer.terrain().unbuiltVisible() == 0;
        }

        @Override
        public void glow(int rgb) {
            glow = rgb;
        }

        int glow() {
            return glow;
        }

        PortalShape.Rect opening() {
            return opening != null ? opening : descriptor.shape().surface();
        }

        /** 0 to 1: how much of their light the worlds give each other. All of it at once after a crossing. */
        float exchange() {
            return !shown ? 0.0F : resumed ? 1.0F : Math.min((System.nanoTime() - shownSince) / 0.6E9F, 1.0F);
        }

        @Override
        public boolean isOpen() {
            return open;
        }

        @Override
        public ClientLevel level() {
            return open ? context.level() : null;
        }

        @Override
        public boolean resumed() {
            return resumed;
        }

        @Override
        public boolean enter() {
            RenderThread.check();
            return open && WorldContextManager.this.enter(context);
        }

        @Override
        public boolean isReady() {
            return !com.NiceMan9018.AetherionCore.aetherion_core.shader.pipeline.PackPipelines.farPending(context.level());
        }

        @Override
        public void close() {
            RenderThread.check();
            if (open) {
                open = false;
                release(this);
            }
        }
    }
}
