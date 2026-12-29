package com.NiceMan9018.AetherionCore.aetherion_core.debug;

import com.NiceMan9018.AetherionCore.aetherion_core.particle.ParticleCollision;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import com.NiceMan9018.AetherionCore.aetherion_core.AetherionConfig;
import com.NiceMan9018.AetherionCore.aetherion_core.chunk.TerrainRenderer;
import com.NiceMan9018.AetherionCore.aetherion_core.mixin.accessor.ParticleAccessor;
import com.NiceMan9018.AetherionCore.aetherion_core.particle.ParticleCulling;
import com.mojang.logging.LogUtils;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.BiConsumer;
import javax.annotation.Nullable;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.particle.Particle;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;

/**
 * Particle culling ({@link ParticleCulling}) at the self-test spot, with the game's ticks frozen so
 * the test particles stay where they are put. P.1 frustum: a particle ahead is drawn, one behind the
 * camera is not, and one that left the view on the left in its last tick (drawn between its two
 * positions) is kept; with NeoForge's box at its current position only (negative control) it is not.
 * P.2 distance (32 blocks): drawn as is at 20, a see-through particle fading at 29 (alpha put back
 * after the draw), an opaque one there drawn as is, both culled at 40; with no limit, drawn.
 * P.3 occlusion: a particle in view inside a section the occlusion search did not reach is culled,
 * the one ahead in the open is not; with the option off, drawn. P.4 screen size: a particle under a
 * pixel across is culled, a normal one at the same distance is not; with the option off, drawn.
 * P.5: a particle at alpha 0.05 is skipped and one at 0.2 drawn (negative control: alpha culling off);
 * budget 10 draws at most 10, the nearest of a line kept and the farthest left out (no budget: drawn).
 * P.6: a particle culled from drawing still updates; with a fence placed by command, vanilla stops a
 * box above it on the fence's raised top, fast physics leaves that box to vanilla and answers one in
 * open air the short way; a particle dropped on the fence rests at 1.5 and one falls in open sky,
 * every short answer checked against vanilla.
 */
final class ParticleSelfTest {
    private static final Logger LOGGER = LogUtils.getLogger();

    private final BiConsumer<String, Boolean> check;
    private final Runnable resetSpot;
    private final List<Particle> spawned = new ArrayList<>();
    private final Set<Particle> watched = Collections.newSetFromMap(new IdentityHashMap<>());
    private int ticks;
    @Nullable
    private Particle ahead;
    @Nullable
    private Particle behind;
    @Nullable
    private Particle edge;
    @Nullable
    private Particle near;
    @Nullable
    private Particle fading;
    @Nullable
    private Particle opaqueInBand;
    @Nullable
    private Particle farSeeThrough;
    @Nullable
    private Particle farOpaque;
    @Nullable
    private Particle buried;
    @Nullable
    private Particle tiny;
    @Nullable
    private Particle clear;
    @Nullable
    private Particle faint;
    private final List<Particle> line = new ArrayList<>();
    private final int savedBudget = AetherionConfig.particleBudget;
    @Nullable
    private Particle rising;
    @Nullable
    private Vec3 risingFrom;
    @Nullable
    private Particle dropped;
    @Nullable
    private BlockPos fence;
    private final boolean savedTiny = AetherionConfig.tinyParticleCulling;
    private float fadingAlpha;
    private final boolean savedOcclusion = AetherionConfig.particleOcclusionCulling;
    private final int savedDistance = AetherionConfig.particleDistance;

    ParticleSelfTest(BiConsumer<String, Boolean> check, Runnable resetSpot) {
        this.check = check;
        this.resetSpot = resetSpot;
    }

    /** One client tick; returns true when done. */
    boolean tick(Minecraft minecraft) {
        ticks++;
        try {
            switch (ticks) {
                case 1 -> {
                    resetSpot.run();
                    command(minecraft, "tick freeze");
                }
                case 20 -> {
                    Camera camera = minecraft.gameRenderer.getMainCamera();
                    Vec3 eye = camera.getPosition();
                    Vec3 look = new Vec3(camera.getLookVector());
                    ahead = spawn(minecraft, eye.add(look.scale(8.0)));
                    behind = spawn(minecraft, eye.subtract(look.scale(8.0)));
                    addSpawned(minecraft);
                    ParticleCulling.watch(watched);
                }
                case 25 -> placeEdgeParticle(minecraft);
                case 32 -> {
                    ParticleCulling.Counts counts = ParticleCulling.last;
                    LOGGER.info("[Aetherion self-test] particles: last frame {} tested, {} culled by the frustum, {} drawn",
                            counts.tested, counts.frustumCulled, counts.drawn);
                    check.accept("particles: a particle 8 blocks ahead is drawn", drawn(ahead));
                    check.accept("particles: a particle 8 blocks behind the camera is culled by the frustum", spawnedOk(behind)
                            && !ParticleCulling.wasDrawn(behind) && counts.frustumCulled > 0);
                    check.accept("particles: a particle that left the view in its last tick, drawn between its two positions,"
                            + " is kept (its box covers both)", drawn(edge));
                    ParticleCulling.vanillaBoundsForTest = true;
                    ParticleCulling.clearDrawn();
                }
                case 38 -> {
                    check.accept("particles (negative control): with NeoForge's box (current position only) the same particle is culled",
                            spawnedOk(edge) && !ParticleCulling.wasDrawn(edge));
                    ParticleCulling.vanillaBoundsForTest = false;
                    // P.2: distance 32 (band 25.6 to 32 for see-through particles).
                    AetherionConfig.particleDistance = 32;
                    Camera camera = minecraft.gameRenderer.getMainCamera();
                    Vec3 eye = camera.getPosition();
                    Vec3 look = new Vec3(camera.getLookVector());
                    Vec3 left = new Vec3(camera.getLeftVector());
                    near = spawn(minecraft, ParticleTypes.END_ROD, eye.add(look.scale(20.0)));
                    fading = spawn(minecraft, ParticleTypes.END_ROD, eye.add(look.scale(29.0)).add(left.scale(1.0)));
                    opaqueInBand = spawn(minecraft, ParticleTypes.FLAME, eye.add(look.scale(29.0)).add(left.scale(-1.0)));
                    farSeeThrough = spawn(minecraft, ParticleTypes.END_ROD, eye.add(look.scale(40.0)).add(left.scale(1.0)));
                    farOpaque = spawn(minecraft, ParticleTypes.FLAME, eye.add(look.scale(40.0)).add(left.scale(-1.0)));
                    addSpawned(minecraft);
                    fadingAlpha = fading == null ? -1.0F : ((ParticleAccessor) fading).aetherion$alpha();
                    ParticleCulling.clearDrawn();
                }
                case 44 -> {
                    ParticleCulling.Counts counts = ParticleCulling.last;
                    float fade = fading == null ? -1.0F : ParticleCulling.drawnFactor(fading);
                    LOGGER.info("[Aetherion self-test] particles at distance 32: last frame {} culled by distance, {} fading;"
                            + " factor at 29 blocks {}", counts.distanceCulled, counts.faded, String.format(Locale.ROOT, "%.3f", fade));
                    check.accept("particles: distance 32, a particle at 20 blocks is drawn as it is",
                            ParticleCulling.drawnFactor(near) == 1.0F);
                    check.accept(String.format(Locale.ROOT, "particles: distance 32, a see-through particle at 29 blocks is drawn"
                            + " fading out (alpha factor %.3f, expected about %.3f)", fade, (32.0 - 29.0) / 6.4),
                            Math.abs(fade - (32.0F - 29.0F) / 6.4F) < 0.02F);
                    check.accept("particles: its alpha is put back after the draw (fading is for that frame only)",
                            fading != null && ((ParticleAccessor) fading).aetherion$alpha() == fadingAlpha);
                    check.accept("particles: distance 32, an opaque particle at 29 blocks is drawn as it is (opaque ones are cut, not faded)",
                            ParticleCulling.drawnFactor(opaqueInBand) == 1.0F);
                    check.accept("particles: distance 32, see-through and opaque particles at 40 blocks are culled",
                            spawnedOk(farSeeThrough) && spawnedOk(farOpaque) && !ParticleCulling.wasDrawn(farSeeThrough)
                                    && !ParticleCulling.wasDrawn(farOpaque) && counts.distanceCulled >= 2);
                    AetherionConfig.particleDistance = 0;
                    ParticleCulling.clearDrawn();
                }
                case 50 -> {
                    check.accept("particles (negative control): with no distance limit the particles at 40 blocks are drawn",
                            ParticleCulling.drawnFactor(farSeeThrough) == 1.0F && ParticleCulling.drawnFactor(farOpaque) == 1.0F);
                    // P.3: a particle in view but inside a section the occlusion search did not reach.
                    AetherionConfig.particleOcclusionCulling = true;
                    Vec3 spot = hiddenSpot(minecraft);
                    if (spot == null) {
                        check.accept("particles: a spot in view inside a section hidden by terrain (for occlusion culling)", false);
                        return finish(minecraft);
                    }
                    buried = spawn(minecraft, spot);
                    addSpawned(minecraft);
                    ParticleCulling.clearDrawn();
                }
                case 56 -> {
                    ParticleCulling.Counts counts = ParticleCulling.last;
                    LOGGER.info("[Aetherion self-test] particles with occlusion culling: last frame {} culled by the frustum, {} by occlusion",
                            counts.frustumCulled, counts.occlusionCulled);
                    check.accept("particles: a particle in view inside a section hidden by terrain is culled by occlusion",
                            spawnedOk(buried) && !ParticleCulling.wasDrawn(buried) && counts.occlusionCulled > 0);
                    check.accept("particles: with occlusion culling the particle 8 blocks ahead in the open is still drawn",
                            ParticleCulling.wasDrawn(ahead));
                    AetherionConfig.particleOcclusionCulling = false;
                    ParticleCulling.clearDrawn();
                }
                case 62 -> {
                    check.accept("particles (negative control): with occlusion culling off the hidden particle is drawn",
                            ParticleCulling.wasDrawn(buried));
                    // P.4: a flame shrunk to a 0.002-block quad, 20 blocks ahead (about 0.15 pixels across).
                    AetherionConfig.tinyParticleCulling = true;
                    Camera camera = minecraft.gameRenderer.getMainCamera();
                    Vec3 at = camera.getPosition().add(new Vec3(camera.getLookVector()).scale(20.0))
                            .add(new Vec3(camera.getLeftVector()).scale(2.0));
                    tiny = spawn(minecraft, at);
                    if (tiny instanceof net.minecraft.client.particle.SingleQuadParticle quad) {
                        quad.scale(0.002F / quad.getQuadSize(0.0F));
                    }
                    addSpawned(minecraft);
                    ParticleCulling.clearDrawn();
                }
                case 68 -> {
                    ParticleCulling.Counts counts = ParticleCulling.last;
                    check.accept(String.format(Locale.ROOT, "particles: a particle under a pixel across (quad %.4f at 20 blocks) is culled"
                                    + " as tiny (%d tiny last frame)", tiny instanceof net.minecraft.client.particle.SingleQuadParticle q
                                    ? q.getQuadSize(0.0F) : -1.0F, counts.sizeCulled),
                            spawnedOk(tiny) && !ParticleCulling.wasDrawn(tiny) && counts.sizeCulled > 0);
                    check.accept("particles: with tiny culling a normal particle at the same distance is drawn",
                            ParticleCulling.wasDrawn(near));
                    AetherionConfig.tinyParticleCulling = false;
                    ParticleCulling.clearDrawn();
                }
                case 74 -> {
                    check.accept("particles (negative control): with tiny culling off the tiny particle is drawn",
                            ParticleCulling.wasDrawn(tiny));
                    // P.5 alpha: flames 12 blocks ahead at alpha 0.05 (vanilla's shader discards it all) and 0.2.
                    Camera camera = minecraft.gameRenderer.getMainCamera();
                    Vec3 eye = camera.getPosition();
                    Vec3 look = new Vec3(camera.getLookVector());
                    Vec3 left = new Vec3(camera.getLeftVector());
                    clear = spawn(minecraft, eye.add(look.scale(12.0)).add(left.scale(3.0)));
                    faint = spawn(minecraft, eye.add(look.scale(12.0)).add(left.scale(-3.0)));
                    addSpawned(minecraft);
                    if (clear != null && faint != null) {
                        ((ParticleAccessor) clear).aetherion$setAlpha(0.05F);
                        ((ParticleAccessor) faint).aetherion$setAlpha(0.2F);
                    }
                    ParticleCulling.clearDrawn();
                }
                case 80 -> {
                    ParticleCulling.Counts counts = ParticleCulling.last;
                    boolean pack = com.NiceMan9018.AetherionCore.aetherion_core.shader.pipeline.PackPipelines.isActive();
                    check.accept("particles: no shader pack is active for the alpha checks (alpha culling is for vanilla's shader)", !pack);
                    check.accept(String.format(Locale.ROOT, "particles: a particle at alpha 0.05 (all discarded by vanilla's shader) is"
                            + " skipped (%d transparent last frame)", counts.alphaCulled),
                            spawnedOk(clear) && !ParticleCulling.wasDrawn(clear) && counts.alphaCulled > 0);
                    check.accept("particles: a particle at alpha 0.2 is drawn", ParticleCulling.wasDrawn(faint));
                    ParticleCulling.alphaOffForTest = true;
                    ParticleCulling.clearDrawn();
                }
                case 86 -> {
                    check.accept("particles (negative control): with alpha culling off the alpha 0.05 particle is drawn",
                            ParticleCulling.wasDrawn(clear));
                    ParticleCulling.alphaOffForTest = false;
                    // P.5 budget: 30 flames in a line 4 to 33 blocks ahead, budget 10.
                    Camera camera = minecraft.gameRenderer.getMainCamera();
                    Vec3 eye = camera.getPosition();
                    Vec3 look = new Vec3(camera.getLookVector());
                    Vec3 left = new Vec3(camera.getLeftVector());
                    for (int i = 0; i < 30; i++) {
                        line.add(spawn(minecraft, eye.add(look.scale(4.0 + i)).add(left.scale(4.0))));
                    }
                    addSpawned(minecraft);
                    AetherionConfig.particleBudget = 10;
                    ParticleCulling.clearDrawn();
                }
                case 92 -> {
                    ParticleCulling.Counts counts = ParticleCulling.last;
                    LOGGER.info("[Aetherion self-test] particles with budget 10: last frame {} drawn, {} over budget",
                            counts.drawn, counts.budgetCulled);
                    check.accept(String.format(Locale.ROOT, "particles: budget 10 draws at most 10 (%d drawn, %d over budget)",
                            counts.drawn, counts.budgetCulled), counts.drawn <= 10 && counts.budgetCulled > 0);
                    check.accept("particles: budget 10 keeps the nearest (4 blocks) and leaves out the farthest (33 blocks)",
                            ParticleCulling.wasDrawn(line.get(0)) && spawnedOk(line.get(29)) && !ParticleCulling.wasDrawn(line.get(29)));
                    AetherionConfig.particleBudget = 0;
                    ParticleCulling.clearDrawn();
                }
                case 98 -> {
                    check.accept("particles (negative control): with no budget the farthest particle of the line is drawn",
                            ParticleCulling.wasDrawn(line.get(29)));
                    // P.6: a smoke particle 8 blocks behind the camera, rising; the particle engine ticked by hand.
                    Camera camera = minecraft.gameRenderer.getMainCamera();
                    Vec3 at = camera.getPosition().subtract(new Vec3(camera.getLookVector()).scale(8.0));
                    rising = spawn(minecraft, ParticleTypes.CAMPFIRE_COSY_SMOKE, at);
                    addSpawned(minecraft);
                    if (rising != null) {
                        rising.setParticleSpeed(0.0, 0.05, 0.0);
                        risingFrom = new Vec3(((ParticleAccessor) rising).aetherion$x(), ((ParticleAccessor) rising).aetherion$y(),
                                ((ParticleAccessor) rising).aetherion$z());
                    }
                    for (int i = 0; i < 5; i++) {
                        minecraft.particleEngine.tick();
                    }
                    ParticleCulling.clearDrawn();
                    // A fence in the air ahead, for the collision checks (only if the spot is air).
                    BlockPos base = BlockPos.containing(camera.getPosition().add(new Vec3(camera.getLookVector()).scale(6.0)))
                            .above(3);
                    if (minecraft.level.getBlockState(base).isAir() && minecraft.level.getBlockState(base.above()).isAir()
                            && minecraft.level.getBlockState(base.above(2)).isAir()) {
                        fence = base;
                        command(minecraft, "setblock " + base.getX() + " " + base.getY() + " " + base.getZ() + " minecraft:oak_fence");
                    }
                }
                case 106 -> {
                    Vec3 now = rising == null ? null : new Vec3(((ParticleAccessor) rising).aetherion$x(),
                            ((ParticleAccessor) rising).aetherion$y(), ((ParticleAccessor) rising).aetherion$z());
                    check.accept(String.format(Locale.ROOT, "particles: a particle culled from drawing (behind the camera) still updates:"
                                    + " rose %.3f blocks in 5 ticks", now == null || risingFrom == null ? -1.0 : now.y - risingFrom.y),
                            spawnedOk(rising) && !ParticleCulling.wasDrawn(rising) && now != null && now.y - risingFrom.y > 0.05);
                    Level level = minecraft.level;
                    boolean placed = fence != null && level.getBlockState(fence).is(Blocks.OAK_FENCE);
                    check.accept("particles: the fence for the collision checks is in place", placed);
                    if (placed) {
                        // A 0.2-block box in the air block above the fence, falling 0.3: the fence's shape (1.5 high) stops it.
                        double cx = fence.getX() + 0.5;
                        double cz = fence.getZ() + 0.5;
                        AABB box = new AABB(cx - 0.1, fence.getY() + 1.6, cz - 0.1, cx + 0.1, fence.getY() + 1.8, cz + 0.1);
                        Vec3 fall = new Vec3(0.0, -0.3, 0.0);
                        Vec3 vanilla = net.minecraft.world.entity.Entity.collideBoundingBox(null, fall, box, level, List.of());
                        check.accept(String.format(Locale.ROOT, "particles: vanilla stops a particle above a fence on the fence's"
                                + " raised top (moves %.3f of -0.300)", vanilla.y), vanilla.y > -0.15 && vanilla.y < -0.05);
                        check.accept("particles: fast physics leaves a box near a fence to vanilla (the fence sticks out of its block)",
                                !ParticleCollision.clear(level, box.expandTowards(fall)));
                        AABB sky = box.move(0.0, 64.0, 0.0);
                        boolean skyClear = ParticleCollision.clear(level, sky.expandTowards(fall));
                        Vec3 skyVanilla = net.minecraft.world.entity.Entity.collideBoundingBox(null, fall, sky, level, List.of());
                        check.accept("particles: fast physics answers a box in open air the short way, as vanilla does",
                                skyClear && skyVanilla.equals(fall));
                        // A real particle dropped onto the fence, every short answer checked against vanilla.
                        dropped = minecraft.particleEngine.createParticle(new net.minecraft.core.particles.BlockParticleOption(
                                ParticleTypes.BLOCK, Blocks.STONE.defaultBlockState()), cx, fence.getY() + 2.4, cz, 0.0, 0.0, 0.0);
                        if (dropped != null) {
                            dropped.setLifetime(100_000);
                            dropped.setParticleSpeed(0.0, -0.1, 0.0);
                            spawned.add(dropped);
                        }
                        // And one falling in open sky 64 blocks up (another section), for the short way.
                        Particle skyDrop = minecraft.particleEngine.createParticle(new net.minecraft.core.particles.BlockParticleOption(
                                ParticleTypes.BLOCK, Blocks.STONE.defaultBlockState()), cx, fence.getY() + 66.4, cz, 0.0, 0.0, 0.0);
                        if (skyDrop != null) {
                            skyDrop.setLifetime(100_000);
                            spawned.add(skyDrop);
                        }
                        addSpawned(minecraft);
                        ParticleCollision.resetCounts();
                        ParticleCollision.verifyForTest = true;
                        for (int i = 0; i < 30; i++) {
                            minecraft.particleEngine.tick();
                        }
                        ParticleCollision.verifyForTest = false;
                        double y = dropped == null ? -1.0 : ((ParticleAccessor) dropped).aetherion$y() - fence.getY();
                        check.accept(String.format(Locale.ROOT, "particles: a particle dropped onto the fence rests on its raised top"
                                + " (%.3f above the fence block, 1.5 expected)", y), dropped != null && Math.abs(y - 1.5) < 0.05);
                        check.accept(String.format(Locale.ROOT, "particles: fast physics agrees with vanilla on every short answer"
                                        + " over 30 ticks (%d short, %d vanilla, %d differ)", ParticleCollision.shortWay,
                                ParticleCollision.vanillaWay, ParticleCollision.mismatches),
                                ParticleCollision.mismatches == 0 && ParticleCollision.shortWay > 0);
                    }
                    return finish(minecraft);
                }
                default -> {
                }
            }
        } catch (RuntimeException e) {
            finish(minecraft);
            throw e;
        }
        return false;
    }

    /** The big particle: just past the point where NeoForge's box leaves the view on the left. */
    private void placeEdgeParticle(Minecraft minecraft) {
        Frustum frustum = ParticleCulling.lastFrustum();
        Camera camera = minecraft.gameRenderer.getMainCamera();
        Vec3 eye = camera.getPosition();
        Vec3 look = new Vec3(camera.getLookVector());
        Vec3 left = new Vec3(camera.getLeftVector());
        Vec3 centre = eye.add(look.scale(10.0));
        Particle probe = spawn(minecraft, centre);
        if (frustum == null || probe == null) {
            check.accept("particles: the frustum and a particle to place at the screen's edge", false);
            return;
        }
        // Largest offset still visible with NeoForge's box (the probe moved by setPos), then a little past it.
        double inside = 0.0;
        double outside = 64.0;
        for (int i = 0; i < 40; i++) {
            double middle = (inside + outside) / 2.0;
            Vec3 at = centre.add(left.scale(middle));
            probe.setPos(at.x, at.y, at.z);
            if (frustum.isVisible(probe.getRenderBoundingBox(0.0F))) {
                inside = middle;
            } else {
                outside = middle;
            }
        }
        probe.remove();
        // Moved out of view in its last tick: now just past the edge, a tick ago 2 blocks inside it.
        Vec3 now = centre.add(left.scale(outside + 0.3));
        Vec3 before = centre.add(left.scale(Math.max(0.0, outside - 2.0)));
        edge = spawn(minecraft, now);
        if (edge == null) {
            check.accept("particles: a particle at the screen's edge", false);
            return;
        }
        addSpawned(minecraft); // sets the previous position to the current one; set it after
        ParticleAccessor p = (ParticleAccessor) edge;
        p.aetherion$setXo(before.x);
        p.aetherion$setYo(before.y);
        p.aetherion$setZo(before.z);
        LOGGER.info("[Aetherion self-test] particles: moving particle {} blocks left of the view's centre line (a tick ago {});"
                        + " NeoForge's box visible {}, Aetherion's box visible {}", String.format(Locale.ROOT, "%.2f", outside + 0.3),
                String.format(Locale.ROOT, "%.2f", Math.max(0.0, outside - 2.0)), frustum.isVisible(edge.getRenderBoundingBox(0.0F)),
                ParticleCulling.stretchedVisible(frustum, edge, edge.getRenderBoundingBox(0.0F)));
    }

    /**
     * A point in the frustum (with a 1-block box) whose chunk section is tracked and was not reached
     * by the last occlusion search, at least a block inside the section: ahead and below the camera.
     */
    @Nullable
    private static Vec3 hiddenSpot(Minecraft minecraft) {
        List<Vec3> spots = hiddenSpots(minecraft, 24, 72, 10, 40, 8, 1);
        if (spots.isEmpty()) {
            return null;
        }
        LOGGER.info("[Aetherion self-test] particles: hidden spot {}", spots.get(0));
        return spots.get(0);
    }

    /**
     * Up to {@code limit} points on a grid ahead of and below the camera (every 2 blocks) that are in
     * the frustum by at least a block, at least 1.5 blocks inside their chunk section, whose section is
     * tracked and was not reached by the last occlusion search.
     */
    static List<Vec3> hiddenSpots(Minecraft minecraft, int nearest, int farthest, int shallowest, int deepest, int sideways,
                                  int limit) {
        List<Vec3> spots = new ArrayList<>();
        TerrainRenderer terrain = TerrainRenderer.primary();
        Frustum frustum = ParticleCulling.lastFrustum();
        if (terrain == null || frustum == null) {
            return spots;
        }
        Camera camera = minecraft.gameRenderer.getMainCamera();
        Vec3 eye = camera.getPosition();
        Vec3 look = new Vec3(camera.getLookVector());
        Vec3 left = new Vec3(camera.getLeftVector());
        for (int forward = nearest; forward <= farthest; forward += 2) {
            for (int down = shallowest; down <= deepest; down += 2) {
                for (int side = -sideways; side <= sideways; side += 2) {
                    Vec3 at = eye.add(look.scale(forward)).add(left.scale(side)).add(0.0, -down, 0.0);
                    if (!inside(at.x) || !inside(at.y) || !inside(at.z)
                            || !inView(frustum, at)) {
                        continue;
                    }
                    var section = terrain.section(net.minecraft.core.SectionPos.posToSectionCoord(at.x),
                            net.minecraft.core.SectionPos.posToSectionCoord(at.y), net.minecraft.core.SectionPos.posToSectionCoord(at.z));
                    if (section != null && !terrain.reached(section)) {
                        spots.add(at);
                        if (spots.size() >= limit) {
                            return spots;
                        }
                    }
                }
            }
        }
        return spots;
    }

    /** The point and the 6 points a block from it are all in the frustum (a particle there is in view). */
    private static boolean inView(Frustum frustum, Vec3 at) {
        for (int i = 0; i < 7; i++) {
            double x = at.x + (i == 1 ? 1.0 : i == 2 ? -1.0 : 0.0);
            double y = at.y + (i == 3 ? 1.0 : i == 4 ? -1.0 : 0.0);
            double z = at.z + (i == 5 ? 1.0 : i == 6 ? -1.0 : 0.0);
            if (!frustum.isVisible(new net.minecraft.world.phys.AABB(x, y, z, x, y, z))) {
                return false;
            }
        }
        return true;
    }

    /** At least 1.5 blocks from the section's faces, so a small particle box stays in that one section. */
    private static boolean inside(double coordinate) {
        double local = coordinate - Math.floor(coordinate / 16.0) * 16.0;
        return local >= 1.5 && local <= 14.5;
    }

    @Nullable
    private Particle spawn(Minecraft minecraft, Vec3 at) {
        return spawn(minecraft, ParticleTypes.FLAME, at);
    }

    @Nullable
    private Particle spawn(Minecraft minecraft, net.minecraft.core.particles.ParticleOptions type, Vec3 at) {
        Particle particle = minecraft.particleEngine.createParticle(type, at.x, at.y, at.z, 0.0, 0.0, 0.0);
        if (particle != null) {
            particle.setLifetime(100_000);
            particle.setParticleSpeed(0.0, 0.0, 0.0);
            spawned.add(particle);
            watched.add(particle);
        }
        return particle;
    }

    private static boolean spawnedOk(@Nullable Particle particle) {
        return particle != null && particle.isAlive();
    }

    private static boolean drawn(@Nullable Particle particle) {
        return spawnedOk(particle) && ParticleCulling.wasDrawn(particle);
    }

    private boolean finish(Minecraft minecraft) {
        ParticleCulling.vanillaBoundsForTest = false;
        AetherionConfig.particleDistance = savedDistance;
        AetherionConfig.particleOcclusionCulling = savedOcclusion;
        AetherionConfig.tinyParticleCulling = savedTiny;
        AetherionConfig.particleBudget = savedBudget;
        ParticleCulling.alphaOffForTest = false;
        ParticleCollision.verifyForTest = false;
        if (fence != null) {
            command(minecraft, "setblock " + fence.getX() + " " + fence.getY() + " " + fence.getZ() + " minecraft:air");
            fence = null;
        }
        ParticleCulling.watch(null);
        spawned.forEach(Particle::remove);
        spawned.clear();
        watched.clear();
        command(minecraft, "tick unfreeze");
        return true;
    }

    /**
     * New particles wait in a queue that only the particle tick empties, and frozen ticks do not run
     * it: one particle tick here (the test particles have no speed and a long life).
     */
    static void addSpawned(Minecraft minecraft) {
        minecraft.particleEngine.tick();
    }

    static void command(Minecraft minecraft, String command) {
        MinecraftServer server = minecraft.getSingleplayerServer();
        if (server != null) {
            server.submit(() -> server.getCommands().performPrefixedCommand(
                    server.createCommandSourceStack().withSuppressedOutput(), command)).join();
        }
    }
}
