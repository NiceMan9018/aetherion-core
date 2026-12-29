package com.NiceMan9018.AetherionCore.aetherion_core.debug;

import com.NiceMan9018.AetherionCore.aetherion_core.AetherionConfig;
import com.NiceMan9018.AetherionCore.aetherion_core.Aetherion_core;
import com.NiceMan9018.AetherionCore.aetherion_core.particle.ParticleCollision;
import com.NiceMan9018.AetherionCore.aetherion_core.particle.ParticleCulling;
import com.mojang.logging.LogUtils;
import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import javax.annotation.Nullable;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.particle.Particle;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RenderFrameEvent;
import org.slf4j.Logger;

/**
 * Particle culling benchmark ({@code -PparticleProfile}). At the self-test spot, with the camera pinned
 * and the game's ticks frozen (no particle moves, ages or spawns), a fixed field of {@value #PER_GROUP}
 * particles per group is made from a seeded random, in clusters of {@value #CLUSTER} within a block
 * (as emitters make them): in view within 24 blocks, behind the camera, in view but inside sections
 * the occlusion search did not reach (caves and rock ahead and below), and far ahead (40 to 96
 * blocks); clusters alternate flames (opaque sheet) and end rods (translucent sheet). Per configuration, alternated twice so drift
 * shows: {@value #WARMUP_FRAMES} warm-up frames, then {@value #MEASURED_FRAMES} measured frames with
 * CPU and GPU time of the particle stages ({@link StageProfiler}) and particles drawn per frame.
 * Writes {@code run/benchmark/particles.csv}.
 */
@EventBusSubscriber(modid = Aetherion_core.MODID, value = Dist.CLIENT)
final class ParticleProfile {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final int PER_GROUP = 4000;
    /** Particles per emitter: they are made in clusters, as real emitters do. */
    private static final int CLUSTER = 16;
    private static final int WARMUP_FRAMES = 150;
    private static final int MEASURED_FRAMES = 600;
    private static final String[] GROUPS = {"in view", "behind", "hidden", "far"};

    /** A culling configuration: what is switched on for it. */
    private record Config(String name, Runnable apply) {
    }

    private enum Step { SETTLE, SPAWN, WARMUP, MEASURE, NEXT }

    @Nullable
    private static Vec3 pinnedPos;
    private static float pinnedYaw;
    private static float pinnedPitch;
    private static volatile long frames;

    private final List<Config> configs = new ArrayList<>();
    private final Map<String, Result> results = new LinkedHashMap<>();
    private final List<Particle> spawned = new ArrayList<>();
    private Step step = Step.SETTLE;
    private int index;
    private int ticks;
    private long framesAtStart;
    private long nanosAtStart;
    private int savedRenderDistance;
    private boolean savedVsync;
    private int savedFramerateLimit;
    private boolean savedHideGui;
    private boolean savedPause;
    private final int savedDistance = AetherionConfig.particleDistance;
    private final boolean savedOcclusion = AetherionConfig.particleOcclusionCulling;
    private final boolean savedTiny = AetherionConfig.tinyParticleCulling;
    private final int savedBudget = AetherionConfig.particleBudget;

    private record Result(double frameMs, double cpuMs, double gpuMs, double drawn, double tested) {
    }

    ParticleProfile() {
        List<Config> once = List.of(
                new Config("no frustum", () -> {
                    reset();
                    ParticleCulling.frustumOffForTest = true;
                }),
                new Config("NeoForge frustum", () -> {
                    reset();
                    ParticleCulling.vanillaBoundsForTest = true;
                }),
                new Config("Aetherion frustum", ParticleProfile::reset),
                new Config("distance 64", () -> {
                    reset();
                    AetherionConfig.particleDistance = 64;
                }),
                new Config("distance 32", () -> {
                    reset();
                    AetherionConfig.particleDistance = 32;
                }),
                new Config("occlusion", () -> {
                    reset();
                    AetherionConfig.particleOcclusionCulling = true;
                }),
                new Config("occlusion + distance 32", () -> {
                    reset();
                    AetherionConfig.particleOcclusionCulling = true;
                    AetherionConfig.particleDistance = 32;
                }),
                new Config("tiny", () -> {
                    reset();
                    AetherionConfig.tinyParticleCulling = true;
                }),
                new Config("budget 4000", () -> {
                    reset();
                    AetherionConfig.particleBudget = 4000;
                }),
                new Config("budget 1000", () -> {
                    reset();
                    AetherionConfig.particleBudget = 1000;
                }),
                new Config("defaults (occlusion + tiny)", () -> {
                    reset();
                    AetherionConfig.particleOcclusionCulling = true;
                    AetherionConfig.tinyParticleCulling = true;
                }));
        for (int round = 1; round <= 2; round++) {
            for (Config config : once) {
                configs.add(new Config(config.name() + (round == 1 ? "" : " #2"), config.apply()));
            }
        }
    }

    /** Every culling switch back to its normal setting. */
    private static void reset() {
        ParticleCulling.frustumOffForTest = false;
        ParticleCulling.vanillaBoundsForTest = false;
        AetherionConfig.particleDistance = 0;
        AetherionConfig.particleOcclusionCulling = false;
        AetherionConfig.tinyParticleCulling = false;
        AetherionConfig.particleBudget = 0;
    }

    @SubscribeEvent
    static void onFramePre(RenderFrameEvent.Pre event) {
        frames++;
        LocalPlayer player = Minecraft.getInstance().player;
        if (pinnedPos == null || player == null) {
            return;
        }
        player.setPos(pinnedPos);
        player.xo = player.xOld = pinnedPos.x;
        player.yo = player.yOld = pinnedPos.y;
        player.zo = player.zOld = pinnedPos.z;
        player.setDeltaMovement(Vec3.ZERO);
        player.setYRot(pinnedYaw);
        player.setXRot(pinnedPitch);
        player.yRotO = pinnedYaw;
        player.xRotO = pinnedPitch;
        player.setYHeadRot(pinnedYaw);
        player.yHeadRotO = pinnedYaw;
    }

    /** One client tick; returns true when finished. */
    boolean tick(Minecraft minecraft) {
        if (minecraft.player == null || minecraft.level == null) {
            return true;
        }
        if (minecraft.screen != null) {
            minecraft.setScreen(null);
        }
        ticks++;
        switch (step) {
            case SETTLE -> {
                if (ticks == 1) {
                    savedRenderDistance = minecraft.options.renderDistance().get();
                    savedVsync = minecraft.options.enableVsync().get();
                    savedFramerateLimit = minecraft.options.framerateLimit().get();
                    savedHideGui = minecraft.options.hideGui;
                    savedPause = minecraft.options.pauseOnLostFocus;
                    minecraft.options.renderDistance().set(12);
                    minecraft.options.enableVsync().set(false);
                    minecraft.getWindow().updateVsync(false);
                    minecraft.options.framerateLimit().set(260);
                    minecraft.getWindow().setFramerateLimit(260);
                    minecraft.options.hideGui = true;
                    minecraft.options.pauseOnLostFocus = false;
                    pinnedPos = minecraft.player.position();
                    pinnedYaw = minecraft.player.getYRot();
                    pinnedPitch = 0.0F;
                    ParticleSelfTest.command(minecraft, "tick freeze");
                } else if (ticks == 150) {
                    // One particle in view, so the particle pass has a frustum to place the field with.
                    Camera camera = minecraft.gameRenderer.getMainCamera();
                    Vec3 at = camera.getPosition().add(new Vec3(camera.getLookVector()).scale(4.0));
                    Particle probe = minecraft.particleEngine.createParticle(ParticleTypes.FLAME, at.x, at.y, at.z, 0.0, 0.0, 0.0);
                    if (probe != null) {
                        probe.setLifetime(1_000_000);
                        spawned.add(probe);
                    }
                    ParticleSelfTest.addSpawned(minecraft);
                } else if (ticks >= 200) {
                    next(Step.SPAWN);
                }
            }
            case SPAWN -> {
                spawnField(minecraft);
                ParticleSelfTest.addSpawned(minecraft);
                configs.get(index).apply().run();
                framesAtStart = frames;
                next(Step.WARMUP);
            }
            case WARMUP -> {
                if (frames - framesAtStart >= WARMUP_FRAMES) {
                    StageProfiler.reset();
                    StageProfiler.enabled = true;
                    ParticleCulling.resetTotals();
                    framesAtStart = frames;
                    nanosAtStart = System.nanoTime();
                    next(Step.MEASURE);
                }
            }
            case MEASURE -> {
                long measured = frames - framesAtStart;
                if (measured >= MEASURED_FRAMES) {
                    double frameMs = (System.nanoTime() - nanosAtStart) / 1.0e6 / measured;
                    StageProfiler.enabled = false;
                    double cpu = 0.0;
                    double gpu = 0.0;
                    for (StageProfiler.Row row : StageProfiler.rows()) {
                        if (row.stage().equals("particles") || row.stage().equals("solid_particles")) {
                            cpu += row.cpuMs();
                            gpu += row.gpuMs();
                        }
                    }
                    ParticleCulling.Counts totals = ParticleCulling.totals;
                    Config config = configs.get(index);
                    Result result = new Result(frameMs, cpu, gpu, totals.drawn / (double) measured,
                            totals.tested / (double) measured);
                    results.put(config.name(), result);
                    LOGGER.info("[Aetherion particles] {}: {} ms a frame, particle stages CPU {} ms GPU {} ms, {} of {} tested drawn"
                                    + " (per frame: {} frustum, {} distance, {} occlusion, {} tiny, {} transparent, {} over budget)",
                            config.name(), fmt(frameMs), fmt(cpu), fmt(gpu), fmt(result.drawn()), fmt(result.tested()),
                            totals.frustumCulled / measured, totals.distanceCulled / measured, totals.occlusionCulled / measured,
                            totals.sizeCulled / measured, totals.alphaCulled / measured, totals.budgetCulled / measured);
                    next(Step.NEXT);
                }
            }
            case NEXT -> {
                if (++index >= configs.size()) {
                    report(minecraft);
                    measureTicks(minecraft);
                    restore(minecraft);
                    return true;
                }
                configs.get(index).apply().run();
                framesAtStart = frames;
                next(Step.WARMUP);
            }
        }
        return false;
    }

    private void next(Step next) {
        step = next;
        ticks = 0;
    }

    private void spawnField(Minecraft minecraft) {
        Camera camera = minecraft.gameRenderer.getMainCamera();
        Vec3 eye = camera.getPosition();
        Vec3 look = new Vec3(camera.getLookVector());
        Vec3 left = new Vec3(camera.getLeftVector());
        Vec3 up = new Vec3(camera.getUpVector());
        Random random = new Random(42L);
        // Hidden: cluster centres in view inside sections the occlusion search did not reach (caves, rock).
        List<Vec3> hidden = ParticleSelfTest.hiddenSpots(minecraft, 12, 96, 4, 48, 40, 4096);
        int[] made = new int[GROUPS.length];
        int clusters = PER_GROUP / CLUSTER;
        for (int group = 0; group < GROUPS.length; group++) {
            for (int c = 0; c < clusters; c++) {
                double d = 2.0 + random.nextDouble() * 22.0;
                Vec3 centre = switch (group) {
                    // In view: a cone ahead (about ±30° across, ±15° up), 2 to 24 blocks.
                    case 0 -> eye.add(look.scale(d)).add(left.scale((random.nextDouble() - 0.5) * d))
                            .add(up.scale((random.nextDouble() - 0.5) * d * 0.5));
                    // Behind: the same cone turned round.
                    case 1 -> eye.subtract(look.scale(d)).add(left.scale((random.nextDouble() - 0.5) * d))
                            .add(up.scale((random.nextDouble() - 0.5) * d * 0.5));
                    case 2 -> hidden.isEmpty() ? null : hidden.get(random.nextInt(hidden.size()));
                    // Far ahead: 40 to 96 blocks, in view.
                    default -> {
                        double far = 40.0 + random.nextDouble() * 56.0;
                        yield eye.add(look.scale(far)).add(left.scale((random.nextDouble() - 0.5) * far))
                                .add(up.scale(random.nextDouble() * far * 0.2));
                    }
                };
                if (centre == null) {
                    continue;
                }
                // An emitter's particles: within a block of its centre, one type per cluster.
                ParticleOptions type = (c & 1) == 0 ? ParticleTypes.FLAME : ParticleTypes.END_ROD;
                for (int i = 0; i < CLUSTER; i++) {
                    Vec3 at = centre.add((random.nextDouble() - 0.5) * 1.6, (random.nextDouble() - 0.5) * 1.6,
                            (random.nextDouble() - 0.5) * 1.6);
                    Particle particle = minecraft.particleEngine.createParticle(type, at.x, at.y, at.z, 0.0, 0.0, 0.0);
                    if (particle != null) {
                        particle.setLifetime(1_000_000);
                        particle.setParticleSpeed(0.0, 0.0, 0.0);
                        spawned.add(particle);
                        made[group]++;
                    }
                }
            }
        }
        LOGGER.info("[Aetherion particles] field: {} in view, {} behind, {} hidden by terrain ({} hidden spots found), {} far"
                + " (clusters of {}; eye {}, yaw {})", made[0], made[1], made[2], hidden.size(), made[3], CLUSTER, eye, camera.getYRot());
    }

    /**
     * P.6: what updating particles costs. The frozen field does not move, so this makes a moving one:
     * 16,000 particles that fall and collide with blocks (block crumbs, rain drops, poofs, campfire
     * smoke) spread round the camera, and times the particle engine's own tick directly, 20 times.
     */
    private void measureTicks(Minecraft minecraft) {
        ParticleOptions crumbs = new net.minecraft.core.particles.BlockParticleOption(ParticleTypes.BLOCK,
                net.minecraft.world.level.block.Blocks.STONE.defaultBlockState());
        ParticleOptions[] each = {crumbs, ParticleTypes.RAIN, ParticleTypes.POOF, ParticleTypes.CAMPFIRE_COSY_SMOKE, ParticleTypes.FLAME};
        String[] names = {"crumbs", "rain", "poof", "smoke", "flame"};
        boolean savedFast = AetherionConfig.fastParticlePhysics;
        AetherionConfig.fastParticlePhysics = true;
        try {
            for (int t = 0; t < each.length; t++) {
                ParticleCollision.offForTest = true;
                measureTicks(minecraft, new ParticleOptions[]{each[t]}, names[t] + " vanilla", true);
                ParticleCollision.offForTest = false;
                measureTicks(minecraft, new ParticleOptions[]{each[t]}, names[t] + " fast physics", true);
            }
            ParticleCollision.offForTest = true;
            measureTicks(minecraft, each, "mixed vanilla", true);
            ParticleCollision.offForTest = false;
            measureTicks(minecraft, each, "mixed fast physics", true);
            measureTicks(minecraft, each, "mixed no collision", false);
            // Every short answer checked against vanilla's own.
            ParticleCollision.verifyForTest = true;
            measureTicks(minecraft, each, "mixed, checking", true);
            LOGGER.info("[Aetherion particles] fast physics check: {} answered the short way, {} by vanilla, {} differ from vanilla",
                    ParticleCollision.shortWay, ParticleCollision.vanillaWay, ParticleCollision.mismatches);
        } finally {
            ParticleCollision.verifyForTest = false;
            ParticleCollision.offForTest = false;
            AetherionConfig.fastParticlePhysics = savedFast;
        }
    }

    private void measureTicks(Minecraft minecraft, ParticleOptions[] types, String name, boolean physics) {
        spawned.forEach(Particle::remove);
        spawned.clear();
        minecraft.particleEngine.tick(); // drop the field
        Camera camera = minecraft.gameRenderer.getMainCamera();
        Vec3 eye = camera.getPosition();
        Random random = new Random(7L);
        int[] made = new int[types.length];
        for (int i = 0; i < 16000; i++) {
            int t = i % types.length;
            double angle = random.nextDouble() * Math.PI * 2.0;
            double d = 2.0 + random.nextDouble() * 30.0;
            Vec3 at = eye.add(Math.cos(angle) * d, random.nextDouble() * 6.0 - 2.0, Math.sin(angle) * d);
            Particle particle = minecraft.particleEngine.createParticle(types[t], at.x, at.y, at.z,
                    (random.nextDouble() - 0.5) * 0.2, random.nextDouble() * 0.1, (random.nextDouble() - 0.5) * 0.2);
            if (particle != null) {
                particle.setLifetime(1_000_000);
                if (!physics) {
                    ((com.NiceMan9018.AetherionCore.aetherion_core.mixin.accessor.ParticleAccessor) particle).aetherion$setHasPhysics(false);
                }
                spawned.add(particle);
                made[t]++;
            }
        }
        ParticleSelfTest.addSpawned(minecraft);
        ParticleCollision.resetCounts();
        long[] nanos = new long[20];
        for (int i = 0; i < nanos.length; i++) {
            long start = System.nanoTime();
            minecraft.particleEngine.tick();
            nanos[i] = System.nanoTime() - start;
        }
        long[] sorted = nanos.clone();
        java.util.Arrays.sort(sorted);
        long alive = spawned.stream().filter(Particle::isAlive).count();
        LOGGER.info("[Aetherion particles] update cost, {}: {} particles ({} still alive after 20 ticks):"
                        + " one tick median {} ms, min {} ms, max {} ms ({} short way, {} vanilla)",
                String.format(Locale.ROOT, "%-24s", name), spawned.size(), alive, fmt(sorted[10] / 1.0e6), fmt(sorted[0] / 1.0e6),
                fmt(sorted[19] / 1.0e6), ParticleCollision.shortWay, ParticleCollision.vanillaWay);
    }

    private void report(Minecraft minecraft) {
        StringBuilder csv = new StringBuilder("config,frame_ms,particle_cpu_ms,particle_gpu_ms,drawn,tested\n");
        LOGGER.info("[Aetherion particles] config                    | frame ms | particle CPU ms | particle GPU ms | drawn  | tested");
        results.forEach((name, r) -> {
            LOGGER.info("[Aetherion particles] {} | {} | {} | {} | {} | {}", String.format(Locale.ROOT, "%-25s", name),
                    String.format(Locale.ROOT, "%8.2f", r.frameMs()), String.format(Locale.ROOT, "%15.3f", r.cpuMs()),
                    String.format(Locale.ROOT, "%15.3f", r.gpuMs()), String.format(Locale.ROOT, "%6.0f", r.drawn()),
                    String.format(Locale.ROOT, "%6.0f", r.tested()));
            csv.append(String.format(Locale.ROOT, "%s,%.3f,%.4f,%.4f,%.1f,%.1f%n", name, r.frameMs(), r.cpuMs(), r.gpuMs(),
                    r.drawn(), r.tested()));
        });
        java.nio.file.Path out = minecraft.gameDirectory.toPath().resolve("benchmark").resolve("particles.csv");
        try {
            Files.createDirectories(out.getParent());
            Files.writeString(out, csv);
            LOGGER.info("[Aetherion particles] written to {}", out);
        } catch (IOException e) {
            LOGGER.warn("[Aetherion particles] could not write {}", out, e);
        }
    }

    private void restore(Minecraft minecraft) {
        pinnedPos = null;
        StageProfiler.enabled = false;
        reset();
        AetherionConfig.particleDistance = savedDistance;
        AetherionConfig.particleOcclusionCulling = savedOcclusion;
        AetherionConfig.tinyParticleCulling = savedTiny;
        AetherionConfig.particleBudget = savedBudget;
        spawned.forEach(Particle::remove);
        spawned.clear();
        ParticleSelfTest.command(minecraft, "tick unfreeze");
        minecraft.options.renderDistance().set(savedRenderDistance);
        minecraft.options.enableVsync().set(savedVsync);
        minecraft.options.framerateLimit().set(savedFramerateLimit);
        minecraft.options.hideGui = savedHideGui;
        minecraft.options.pauseOnLostFocus = savedPause;
    }

    private static String fmt(double value) {
        return String.format(Locale.ROOT, "%.3f", value);
    }
}
