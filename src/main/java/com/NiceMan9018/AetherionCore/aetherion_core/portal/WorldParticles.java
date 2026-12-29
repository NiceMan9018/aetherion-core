package com.NiceMan9018.AetherionCore.aetherion_core.portal;

import com.NiceMan9018.AetherionCore.aetherion_core.api.viewport.PortalShape;
import com.NiceMan9018.AetherionCore.aetherion_core.api.viewport.ViewportDescriptor;
import com.NiceMan9018.AetherionCore.aetherion_core.mixin.accessor.LevelRendererAccessor;
import com.NiceMan9018.AetherionCore.aetherion_core.mixin.accessor.ParticleEngineAccessor;
import com.NiceMan9018.AetherionCore.aetherion_core.world.RenderWorldContext;
import com.mojang.logging.LogUtils;
import it.unimi.dsi.fastutil.objects.Object2IntOpenHashMap;
import java.util.ArrayDeque;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Queue;
import java.util.SortedMap;
import java.util.TreeMap;
import javax.annotation.Nullable;
import net.minecraft.client.Minecraft;
import net.minecraft.client.ParticleStatus;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.particle.Particle;
import net.minecraft.client.particle.ParticleEngine;
import net.minecraft.client.particle.ParticleRenderType;
import net.minecraft.client.particle.TrackingEmitter;
import net.minecraft.core.particles.ParticleGroup;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;

/**
 * The particles of one secondary world. There is one {@link ParticleEngine}, which mods register their particles with
 * and hook into, so a world behind a portal has no engine of its own: its particles are put into the engine while
 * something is done with them ({@link #with}), and the player's are put back after. Render thread only.
 */
public final class WorldParticles {
    private static final Logger LOGGER = LogUtils.getLogger();
    /** As vanilla: particles start at most this far from the viewer. */
    private static final double REACH_SQ = 32.0 * 32.0;
    /** Ticks after the world was last drawn during which new particles still start. */
    private static final int LINGER = 20;

    /** Whose particles are in the engine; null for the player's world. */
    @Nullable
    private static WorldParticles inside;

    private final ClientLevel level;
    private Map<ParticleRenderType, Queue<Particle>> particles;
    private Queue<TrackingEmitter> emitters = new ArrayDeque<>();
    private Queue<Particle> toAdd = new ArrayDeque<>();
    private Object2IntOpenHashMap<ParticleGroup> counts = new Object2IntOpenHashMap<>();

    /** The point of the exit nearest to the virtual camera: where a viewer in this world would stand. */
    @Nullable
    private Vec3 center;
    private int framesSeen = -1;
    private int idle = LINGER;
    private boolean failed;
    /** Particles started here so far (self-test). */
    public long spawned;

    public WorldParticles(ClientLevel level) {
        this.level = level;
        Map<ParticleRenderType, Queue<Particle>> engine = ((ParticleEngineAccessor) Minecraft.getInstance().particleEngine).aetherion$particles();
        this.particles = engine instanceof SortedMap<ParticleRenderType, Queue<Particle>> sorted ? new TreeMap<>(sorted.comparator())
                : new LinkedHashMap<>();
    }

    /** Runs {@code work} with this world's particles in the engine. */
    public void with(Runnable work) {
        if (inside == this) {
            work.run();
            return;
        }
        WorldParticles outer = inside;
        if (outer != null) {
            outer.exchange();
        }
        exchange();
        inside = this;
        try {
            work.run();
        } finally {
            exchange();
            inside = outer;
            if (outer != null) {
                outer.exchange();
            }
        }
    }

    private void exchange() {
        ParticleEngineAccessor engine = (ParticleEngineAccessor) Minecraft.getInstance().particleEngine;
        Map<ParticleRenderType, Queue<Particle>> p = engine.aetherion$particles();
        engine.aetherion$setParticles(particles);
        particles = p;
        Queue<TrackingEmitter> e = engine.aetherion$emitters();
        engine.aetherion$setEmitters(emitters);
        emitters = e;
        Queue<Particle> a = engine.aetherion$toAdd();
        engine.aetherion$setToAdd(toAdd);
        toAdd = a;
        Object2IntOpenHashMap<ParticleGroup> c = engine.aetherion$counts();
        engine.aetherion$setCounts(counts);
        counts = c;
        ClientLevel l = engine.aetherion$getLevel();
        engine.aetherion$setLevel(otherLevel == null ? level : otherLevel);
        otherLevel = otherLevel == null ? l : null;
    }

    /** The engine's level while this world is in it. */
    @Nullable
    private ClientLevel otherLevel;

    /** The player is about to leave this world: what hangs in the air there still shows through the portal. */
    public static WorldParticles ofWorldLeft(ClientLevel level) {
        WorldParticles left = new WorldParticles(level);
        if (inside == null) {
            left.exchange();
            left.otherLevel = null;
        }
        return left;
    }

    /** The player has gone into this world: its particles stay in the engine, those of the world left are dropped. */
    public void handOver() {
        if (inside != null || failed || Minecraft.getInstance().level != level) {
            return;
        }
        exchange();
        otherLevel = null;
        particles.clear();
        emitters.clear();
        toAdd.clear();
        counts.clear();
        failed = true; // spent
    }

    /** For what vanilla puts into the engine directly: {@link #with}, unless this world goes without particles. */
    public void add(Runnable work) {
        if (!failed) {
            spawned++;
            with(work);
        }
    }

    /** As {@code LevelRenderer.addParticle}, for a viewer at the exit. Null if there is none. */
    @Nullable
    public Particle spawn(ParticleOptions options, boolean force, boolean decreased, double x, double y, double z,
                      double xSpeed, double ySpeed, double zSpeed) {
        if (failed || center == null) {
            return null;
        }
        if (!force) {
            ParticleStatus status = Minecraft.getInstance().options.particles().get();
            if (decreased && status == ParticleStatus.MINIMAL && level.random.nextInt(10) == 0) {
                status = ParticleStatus.DECREASED;
            }
            if (status == ParticleStatus.DECREASED && level.random.nextInt(3) == 0) {
                status = ParticleStatus.MINIMAL;
            }
            if (status == ParticleStatus.MINIMAL || center.distanceToSqr(x, y, z) > REACH_SQ) {
                return null;
            }
        }
        spawned++;
        Particle[] made = new Particle[1];
        with(() -> made[0] = Minecraft.getInstance().particleEngine.createParticle(options, x, y, z, xSpeed, ySpeed, zSpeed));
        return made[0];
    }

    /** After the world's own tick, inside its {@code ContextScope}: what vanilla does each tick around the player. */
    public void tick(Minecraft minecraft, RenderWorldContext context) {
        ViewportDescriptor descriptor = context.steeringDescriptor();
        if (failed || descriptor == null) {
            return;
        }
        center = exitPoint(descriptor, minecraft.gameRenderer.getMainCamera().getPosition());
        SecondaryWorldRenderer renderer = context.portalRenderer();
        int frames = renderer == null ? -1 : renderer.framesDrawn;
        idle = frames == framesSeen ? idle + 1 : 0;
        framesSeen = frames;
        if (!level.tickRateManager().runsNormally()) {
            return;
        }
        try {
            with(() -> {
                if (idle < LINGER) {
                    level.animateTick(Mth.floor(center.x), Mth.floor(center.y), Mth.floor(center.z));
                    tickRain(minecraft);
                }
                minecraft.particleEngine.tick();
            });
        } catch (RuntimeException e) {
            fail(e);
        }
    }

    /** The splashes. The sound is silenced in secondary worlds; its timer belongs to the player's world. */
    private void tickRain(Minecraft minecraft) {
        LevelRendererAccessor renderer = (LevelRendererAccessor) minecraft.levelRenderer;
        ClientLevel previous = renderer.aetherion$getLevel();
        int sound = renderer.aetherion$getRainSoundTime();
        PortalCamera viewer = new PortalCamera();
        viewer.place(center, new Vec3(0.0, 0.0, 1.0));
        renderer.aetherion$setLevel(level);
        try {
            minecraft.levelRenderer.tickRain(viewer);
        } finally {
            renderer.aetherion$setLevel(previous);
            renderer.aetherion$setRainSoundTime(sound);
        }
    }

    public ClientLevel level() {
        return level;
    }

    public boolean failed() {
        return failed;
    }

    /** Such as another mod's particle that cannot cope with a second world: this one goes without from now on. */
    void fail(RuntimeException e) {
        failed = true;
        particles.clear();
        emitters.clear();
        toAdd.clear();
        counts.clear();
        LOGGER.error("Particles of {} behind a portal failed; they are left out", level.dimension().location(), e);
    }

    /** The point of the exit nearest to where the viewer's eye is carried to. */
    public static Vec3 exitPoint(ViewportDescriptor descriptor, Vec3 eye) {
        Vec3 point = descriptor.shape().center();
        PortalShape.Rect rect = descriptor.shape().surface();
        Vec3 offset = eye.subtract(point);
        point = point.add(rect.right().scale(Mth.clamp(offset.dot(rect.right()), -rect.width() * 0.5, rect.width() * 0.5)))
                .add(rect.up().scale(Mth.clamp(offset.dot(rect.up()), -rect.height() * 0.5, rect.height() * 0.5)));
        return descriptor.transform().applyToPosition(point);
    }

    public int count() {
        return particles.values().stream().mapToInt(Queue::size).sum();
    }
}
