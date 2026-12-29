package com.NiceMan9018.AetherionCore.aetherion_core.particle;

import com.NiceMan9018.AetherionCore.aetherion_core.AetherionConfig;
import com.NiceMan9018.AetherionCore.aetherion_core.Aetherion_core;
import com.NiceMan9018.AetherionCore.aetherion_core.chunk.TerrainRenderer;
import com.NiceMan9018.AetherionCore.aetherion_core.mixin.accessor.FrustumInvoker;
import com.NiceMan9018.AetherionCore.aetherion_core.mixin.accessor.ParticleAccessor;
import com.NiceMan9018.AetherionCore.aetherion_core.mixin.accessor.ParticleEngineAccessor;
import com.NiceMan9018.AetherionCore.aetherion_core.portal.PortalRenderer;
import com.NiceMan9018.AetherionCore.aetherion_core.shader.pipeline.PackPipelines;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Set;
import javax.annotation.Nullable;
import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.particle.Particle;
import net.minecraft.client.particle.ParticleEngine;
import net.minecraft.client.particle.ParticleRenderType;
import net.minecraft.client.particle.SingleQuadParticle;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RenderFrameEvent;

/**
 * Particle culling: which particles {@code ParticleEngine.render} draws ({@code ParticleEngineMixin}).
 * Render thread only.
 *
 * <p><b>Frustum (P.1).</b> NeoForge already skips particles whose {@code getRenderBoundingBox} is
 * outside the view: the collision box grown by one block, or for quad particles their position
 * ± the quad size (which covers a camera-facing quad against every frustum plane). That box is at
 * the particle's current-tick position, but the particle is drawn between its previous and current
 * positions, so a fast one (sparks, debris, drips) leaving the screen was culled while still drawn
 * inside the view. The box is stretched back to the previous position. Boxes are only ever grown,
 * never shrunk (a mod's own bigger box stays), and {@link AABB#INFINITE} (a particle that must not be
 * culled) is left alone.
 *
 * <p><b>Distance (P.2).</b> With {@code particleDistance} set, particles farther than that from the
 * camera (where they are drawn this frame) are skipped. See-through particles fade out over the last
 * fifth of the distance (at least 4 blocks) so they do not pop: their alpha is scaled for the draw
 * and put back after it. Opaque particles ignore alpha, so they are cut at the distance. Particles
 * with an infinite box are exempt here too.
 *
 * <p><b>Occlusion (P.3).</b> With {@code particleOcclusionCulling} and Aetherion's terrain renderer,
 * a particle is skipped when every chunk section its box (the frustum's stretched box) touches was
 * not reached by this frame's occlusion search, as entity culling does
 * ({@link TerrainRenderer#boxOccluded}): terrain hides the whole section. Anything uncertain stays
 * drawn. Particles are mostly made in clusters, so the answer for the last single section is kept
 * until the next search.
 *
 * <p><b>Screen size (P.4).</b> With {@code tinyParticleCulling}, a quad particle whose quad would be
 * less than {@value #MIN_PIXELS} pixel across on screen is skipped: such a quad only covers a pixel
 * centre now and then, so it shows as a flickering dot. Its width in pixels is {@code 2 × quad size ×
 * pixels per block at distance 1 ÷ distance}, where pixels per block at distance 1 is half the render
 * height times the projection's vertical scale (FOV and zoom included). Particles that are not
 * single quads (their size is not known) are not size-culled.
 *
 * <p><b>Alpha and budget (P.5).</b> Vanilla's particle shader discards fragments whose alpha is below
 * {@value #ALPHA_DISCARD}, and texture alpha is at most 1, so a plain quad particle (one that draws
 * itself with {@code SingleQuadParticle}'s own {@code render}) on a vanilla sheet whose alpha, times
 * its distance fade, is below that draws nothing: it is skipped, always, without a shader pack (a
 * pack's programs may treat alpha differently). Particles already removed (dead, purged at the next
 * tick) are skipped too. With {@code particleBudget} set and more particles in front of the camera
 * than that, one pass per frame over the engine's particles finds the squared distance of the
 * budget-th nearest ({@link ParticleBudget}); farther ones are skipped. The pass counts particles in
 * front of the camera (a 2-block margin) whether or not they end up drawn.
 */
@EventBusSubscriber(modid = Aetherion_core.MODID, value = Dist.CLIENT)
public final class ParticleCulling {
    /** P.5: vanilla's particle shader discards fragments with less alpha than this. */
    public static final float ALPHA_DISCARD = 0.1F;
    /** Self-test negative control: alpha culling off. */
    public static volatile boolean alphaOffForTest;

    /** Plain quad particles: those drawn by {@code SingleQuadParticle}'s own {@code render}. */
    private static final ClassValue<Boolean> PLAIN_QUAD = new ClassValue<>() {
        @Override
        protected Boolean computeValue(Class<?> type) {
            if (!SingleQuadParticle.class.isAssignableFrom(type)) {
                return false;
            }
            try {
                return type.getMethod("render", com.mojang.blaze3d.vertex.VertexConsumer.class, Camera.class, float.class)
                        .getDeclaringClass() == SingleQuadParticle.class;
            } catch (NoSuchMethodException | SecurityException e) {
                return false;
            }
        }
    };

    /** P.4: the narrowest quad drawn, in pixels. */
    public static final double MIN_PIXELS = 1.0;

    /** Self-test negative control: NeoForge's box as it is (at the current-tick position only). */
    public static volatile boolean vanillaBoundsForTest;
    /** Benchmark baseline: no frustum test at all. */
    public static volatile boolean frustumOffForTest;

    /** Counters for this frame and the last finished one (F3, self-test, benchmark). */
    public static final class Counts {
        public int tested;
        public int frustumCulled;
        public int distanceCulled;
        public int occlusionCulled;
        public int sizeCulled;
        public int alphaCulled;
        public int budgetCulled;
        public int faded;
        public int drawn;

        void clear() {
            tested = frustumCulled = distanceCulled = occlusionCulled = sizeCulled = alphaCulled = budgetCulled = faded = drawn = 0;
        }

        void copy(Counts from) {
            tested = from.tested;
            frustumCulled = from.frustumCulled;
            distanceCulled = from.distanceCulled;
            occlusionCulled = from.occlusionCulled;
            sizeCulled = from.sizeCulled;
            alphaCulled = from.alphaCulled;
            budgetCulled = from.budgetCulled;
            faded = from.faded;
            drawn = from.drawn;
        }

        void add(Counts from) {
            tested += from.tested;
            frustumCulled += from.frustumCulled;
            distanceCulled += from.distanceCulled;
            occlusionCulled += from.occlusionCulled;
            sizeCulled += from.sizeCulled;
            alphaCulled += from.alphaCulled;
            budgetCulled += from.budgetCulled;
            faded += from.faded;
            drawn += from.drawn;
        }
    }

    private static final Counts current = new Counts();
    public static final Counts last = new Counts();
    /** Sums since {@link #resetTotals} (benchmark: drawn particles per frame). */
    public static final Counts totals = new Counts();

    @Nullable
    private static Frustum lastFrustum;
    /** The particle whose stretched box was last tested, and that box (the occlusion test reuses it). */
    @Nullable
    private static Particle tested;
    private static double minX, minY, minZ, maxX, maxY, maxZ;
    /** The occlusion answer for one section, kept while the search stamp is the same. */
    private static long cachedSection = Long.MIN_VALUE;
    private static long cachedStamp = Long.MIN_VALUE;
    private static boolean cachedOccluded;
    /** The particle whose box the frustum tests next. */
    @Nullable
    private static Particle boxParticle;
    /** The particle whose box was just tested, if that box was infinite (exempt from culling). */
    @Nullable
    private static Particle exempt;
    @Nullable
    private static Set<Particle> watched;
    private static final Map<Particle, Float> watchedDrawn = new IdentityHashMap<>();

    private ParticleCulling() {
    }

    /** The world behind a portal whose particles are being drawn: its terrain and the exit plane, relative to its eye. */
    @Nullable
    private static TerrainRenderer farTerrain;
    @Nullable
    private static float[] farPlane;
    /** Particles drawn behind portals so far (self-test). */
    public static long farDrawn;

    /** Draws the particles of a world behind a portal: culled with its own terrain and budget, none before the exit. */
    public static void drawFar(TerrainRenderer terrain, float[] exitPlane, Runnable draw) {
        long savedFrame = budgetFrame;
        double savedLimit = budgetLimitSq;
        budgetFrame = -1L;
        farTerrain = terrain;
        farPlane = exitPlane;
        cachedSection = Long.MIN_VALUE;
        pixelsPerBlock = -1.0;
        try {
            draw.run();
        } finally {
            farTerrain = null;
            farPlane = null;
            budgetFrame = savedFrame;
            budgetLimitSq = savedLimit;
            cachedSection = Long.MIN_VALUE;
            pixelsPerBlock = -1.0;
        }
    }

    /**
     * Whether a portal's surface hides a particle: those before it are not in the picture. Right behind it the surface cuts
     * the frame's blocks open, and a particle inside one, which nobody sees otherwise, would show, black without any light.
     */
    private static boolean hiddenByPortal(Particle particle, Camera camera, float partialTick) {
        if (farPlane == null && PortalRenderer.viewerClip() == null) {
            return false;
        }
        ParticleAccessor p = (ParticleAccessor) particle;
        double x = Mth.lerp(partialTick, p.aetherion$xo(), p.aetherion$x());
        double y = Mth.lerp(partialTick, p.aetherion$yo(), p.aetherion$y());
        double z = Mth.lerp(partialTick, p.aetherion$zo(), p.aetherion$z());
        Vec3 eye = camera.getPosition();
        double behind = farPlane == null ? PortalRenderer.behindSurface(x, y, z)
                : farPlane[0] * (x - eye.x) + farPlane[1] * (y - eye.y) + farPlane[2] * (z - eye.z) + farPlane[3];
        if (behind < 0.0 || behind > 1.0) {
            return behind < 0.0;
        }
        ClientLevel level = ((ParticleEngineAccessor) Minecraft.getInstance().particleEngine).aetherion$getLevel();
        BlockPos at = BlockPos.containing(x, y, z);
        return level != null && level.getBlockState(at).isSolidRender(level, at);
    }

    @SubscribeEvent
    static void onFrame(RenderFrameEvent.Pre event) {
        frameStart();
    }

    /** At the start of each frame: the finished frame's counts become {@link #last}. */
    public static void frameStart() {
        last.copy(current);
        cachedSection = Long.MIN_VALUE; // sections can be added or removed between frames
        pixelsPerBlock = -1.0; // the projection and the render size can change between frames
        frame++;
        totals.add(current);
        current.clear();
    }

    public static void resetTotals() {
        totals.clear();
    }

    /**
     * Remembers whose box the frustum is about to test (the box itself is returned as it is: the
     * stretch is applied in {@link #frustumVisible} without allocating a box per particle).
     */
    public static AABB renderBox(Particle particle, AABB box, float partialTick) {
        boxParticle = particle;
        exempt = box.isInfinite() ? particle : null;
        return box;
    }

    /**
     * The frustum test, counted: the particle's box stretched back to where it was a tick ago (it is
     * drawn between the two positions); NeoForge's own test as it is for the negative control and
     * infinite boxes. Off for the benchmark's baseline.
     */
    public static boolean frustumVisible(Frustum frustum, AABB box, Operation<Boolean> original) {
        lastFrustum = frustum;
        current.tested++;
        Particle particle = boxParticle;
        boxParticle = null;
        tested = null;
        if (particle == null || box.isInfinite()) {
            return frustumOffForTest || count(original.call(frustum, box));
        }
        ParticleAccessor p = (ParticleAccessor) particle;
        double dx = vanillaBoundsForTest ? 0.0 : p.aetherion$xo() - p.aetherion$x();
        double dy = vanillaBoundsForTest ? 0.0 : p.aetherion$yo() - p.aetherion$y();
        double dz = vanillaBoundsForTest ? 0.0 : p.aetherion$zo() - p.aetherion$z();
        minX = box.minX + Math.min(0.0, dx);
        minY = box.minY + Math.min(0.0, dy);
        minZ = box.minZ + Math.min(0.0, dz);
        maxX = box.maxX + Math.max(0.0, dx);
        maxY = box.maxY + Math.max(0.0, dy);
        maxZ = box.maxZ + Math.max(0.0, dz);
        tested = particle;
        if (frustumOffForTest) {
            return true;
        }
        return count(((FrustumInvoker) frustum).aetherion$cubeInFrustum(minX, minY, minZ, maxX, maxY, maxZ));
    }

    private static boolean count(boolean visible) {
        if (!visible) {
            current.frustumCulled++;
        }
        return visible;
    }

    /** Whether {@code box}, stretched back to the particle's previous-tick position, is in the frustum. */
    public static boolean stretchedVisible(Frustum frustum, Particle particle, AABB box) {
        ParticleAccessor p = (ParticleAccessor) particle;
        double dx = p.aetherion$xo() - p.aetherion$x();
        double dy = p.aetherion$yo() - p.aetherion$y();
        double dz = p.aetherion$zo() - p.aetherion$z();
        return ((FrustumInvoker) frustum).aetherion$cubeInFrustum(
                box.minX + Math.min(0.0, dx), box.minY + Math.min(0.0, dy), box.minZ + Math.min(0.0, dz),
                box.maxX + Math.max(0.0, dx), box.maxY + Math.max(0.0, dy), box.maxZ + Math.max(0.0, dz));
    }

    /**
     * Called for each particle that passed the frustum: below 0 skips it, below 1 is the factor its
     * alpha is drawn with (fading out), 1 draws it as it is.
     */
    public static float draw(Particle particle, Camera camera, float partialTick) {
        if (!particle.isAlive()) {
            current.alphaCulled++;
            return -1.0F;
        }
        if (hiddenByPortal(particle, camera, partialTick)) {
            current.occlusionCulled++;
            return -1.0F;
        }
        float factor = 1.0F;
        int limit = AetherionConfig.particleDistance;
        boolean tiny = AetherionConfig.tinyParticleCulling && particle instanceof SingleQuadParticle;
        boolean budget = budgetLimitSq < Double.POSITIVE_INFINITY;
        if ((limit > 0 || tiny || budget) && exempt != particle) {
            ParticleAccessor p = (ParticleAccessor) particle;
            Vec3 eye = camera.getPosition();
            double dx = Mth.lerp(partialTick, p.aetherion$xo(), p.aetherion$x()) - eye.x;
            double dy = Mth.lerp(partialTick, p.aetherion$yo(), p.aetherion$y()) - eye.y;
            double dz = Mth.lerp(partialTick, p.aetherion$zo(), p.aetherion$z()) - eye.z;
            double distanceSq = dx * dx + dy * dy + dz * dz;
            if (limit > 0) {
                factor = ParticleDistance.factor(distanceSq, limit, particle.getRenderType().isTranslucent());
                if (factor <= 0.0F) {
                    current.distanceCulled++;
                    return -1.0F;
                }
            }
            if (tiny && tooSmall(((SingleQuadParticle) particle).getQuadSize(partialTick), distanceSq)) {
                current.sizeCulled++;
                return -1.0F;
            }
            if (budget && distanceSq > budgetLimitSq) {
                current.budgetCulled++;
                return -1.0F;
            }
        }
        if (!alphaOffForTest && exempt != particle && ((ParticleAccessor) particle).aetherion$alpha() * factor < ALPHA_DISCARD
                && VANILLA_SHEETS.contains(particle.getRenderType()) && PLAIN_QUAD.get(particle.getClass())
                && !PackPipelines.isActive() && !com.NiceMan9018.AetherionCore.aetherion_core.nativepack.NativePacks.isActive()) {
            current.alphaCulled++;
            return -1.0F;
        }
        if (AetherionConfig.particleOcclusionCulling && exempt != particle && tested == particle && occluded()) {
            current.occlusionCulled++;
            return -1.0F;
        }
        if (factor < 1.0F) {
            current.faded++;
        }
        current.drawn++;
        if (farPlane != null) {
            farDrawn++;
        }
        if (watched != null && watched.contains(particle)) {
            watchedDrawn.put(particle, factor);
        }
        return factor;
    }

    /** The sheets vanilla's particle shader draws (with its alpha discard). */
    private static final java.util.Set<ParticleRenderType> VANILLA_SHEETS = java.util.Set.of(ParticleRenderType.TERRAIN_SHEET,
            ParticleRenderType.PARTICLE_SHEET_OPAQUE, ParticleRenderType.PARTICLE_SHEET_TRANSLUCENT, ParticleRenderType.PARTICLE_SHEET_LIT);

    // Budget (P.5): computed once a frame, at the first particle pass.
    private static long frame;
    private static long budgetFrame = -1L;
    private static double budgetLimitSq = Double.POSITIVE_INFINITY;
    private static float[] distances = new float[1024];

    /**
     * At the start of each particle pass: once a frame, with a budget and more particles in front of
     * the camera than it, the squared distance of the budget-th nearest; otherwise no limit.
     */
    public static void beginRender(ParticleEngine engine, Camera camera) {
        if (budgetFrame == frame) {
            return;
        }
        budgetFrame = frame;
        budgetLimitSq = Double.POSITIVE_INFINITY;
        int budget = AetherionConfig.particleBudget;
        if (budget <= 0) {
            return;
        }
        Map<ParticleRenderType, java.util.Queue<Particle>> byType = ((ParticleEngineAccessor) engine).aetherion$particles();
        int total = 0;
        for (java.util.Queue<Particle> queue : byType.values()) {
            total += queue.size();
        }
        if (total <= budget) {
            return;
        }
        if (distances.length < total) {
            distances = new float[Math.max(total, distances.length * 2)];
        }
        Vec3 eye = camera.getPosition();
        org.joml.Vector3f look = camera.getLookVector();
        int n = 0;
        for (Map.Entry<ParticleRenderType, java.util.Queue<Particle>> entry : byType.entrySet()) {
            if (entry.getKey() == ParticleRenderType.NO_RENDER) {
                continue;
            }
            for (Particle particle : entry.getValue()) {
                ParticleAccessor p = (ParticleAccessor) particle;
                double dx = p.aetherion$x() - eye.x;
                double dy = p.aetherion$y() - eye.y;
                double dz = p.aetherion$z() - eye.z;
                if (dx * look.x() + dy * look.y() + dz * look.z() < -2.0 || n >= distances.length) {
                    continue; // behind the camera
                }
                distances[n++] = (float) (dx * dx + dy * dy + dz * dz);
            }
        }
        if (n > budget) {
            budgetLimitSq = ParticleBudget.kthSmallest(distances, n, budget - 1);
        }
    }

    /** Pixels per block at distance 1 this frame (render thread; recomputed once a frame). */
    private static double pixelsPerBlock = -1.0;

    /** Whether a quad of this half size at this squared distance is narrower than {@link #MIN_PIXELS}. */
    private static boolean tooSmall(float quadSize, double distanceSq) {
        if (pixelsPerBlock < 0.0) {
            pixelsPerBlock = Math.abs(RenderSystem.getProjectionMatrix().m11())
                    * Minecraft.getInstance().getMainRenderTarget().height * 0.5;
        }
        return ParticleSize.narrowerThan(quadSize, distanceSq, pixelsPerBlock, MIN_PIXELS);
    }

    /** Whether terrain hides every section the last tested box touches (Aetherion's renderer only). */
    private static boolean occluded() {
        TerrainRenderer terrain = farPlane != null ? farTerrain : TerrainRenderer.primary();
        if (terrain == null) {
            return false;
        }
        long stamp = terrain.searchStamp();
        int x0 = SectionPos.posToSectionCoord(minX), y0 = SectionPos.posToSectionCoord(minY), z0 = SectionPos.posToSectionCoord(minZ);
        boolean single = x0 == SectionPos.posToSectionCoord(maxX) && y0 == SectionPos.posToSectionCoord(maxY)
                && z0 == SectionPos.posToSectionCoord(maxZ);
        if (!single) {
            return terrain.boxOccluded(minX, minY, minZ, maxX, maxY, maxZ);
        }
        long key = SectionPos.asLong(x0, y0, z0);
        if (key != cachedSection || stamp != cachedStamp) {
            cachedSection = key;
            cachedStamp = stamp;
            cachedOccluded = terrain.boxOccluded(minX, minY, minZ, maxX, maxY, maxZ);
        }
        return cachedOccluded;
    }

    // ------------------------------------------------------------------ self-test

    /** The frustum the particles were last tested against (self-test placement). */
    @Nullable
    public static Frustum lastFrustum() {
        return lastFrustum;
    }

    /** Records which of these particles get drawn ({@link #watchedDrawn}); null stops. */
    public static void watch(@Nullable Set<Particle> particles) {
        watched = particles;
        watchedDrawn.clear();
    }

    public static boolean wasDrawn(Particle particle) {
        return watchedDrawn.containsKey(particle);
    }

    /** The alpha factor a watched particle was last drawn with (1 when not faded), or -1 if not drawn. */
    public static float drawnFactor(Particle particle) {
        Float factor = watchedDrawn.get(particle);
        return factor == null ? -1.0F : factor;
    }

    public static void clearDrawn() {
        watchedDrawn.clear();
    }
}
