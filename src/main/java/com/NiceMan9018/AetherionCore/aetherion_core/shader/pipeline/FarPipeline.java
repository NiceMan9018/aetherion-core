package com.NiceMan9018.AetherionCore.aetherion_core.shader.pipeline;

import com.NiceMan9018.AetherionCore.aetherion_core.shader.pack.ProgramSet;
import com.NiceMan9018.AetherionCore.aetherion_core.shader.pack.ShaderPack;
import com.NiceMan9018.AetherionCore.aetherion_core.shader.uniform.UniformValues;
import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.logging.LogUtils;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.function.ToIntFunction;
import javax.annotation.Nullable;
import net.minecraft.Util;
import org.slf4j.Logger;

/**
 * The pipeline of a dimension the player is not in: made ready a little every frame while a portal there is
 * open, then used to draw what is behind the portal, and by the player's own world once they walk through.
 * Afterwards the one they left stays here for the view back. Render thread only.
 */
final class FarPipeline {
    private static final Logger LOGGER = LogUtils.getLogger();
    /** Time a frame may spend on getting ready; a single step can take longer. */
    private static final long BUDGET_NANOS = 3_000_000L;
    /** A second pipeline is not worth pushing textures out of video memory for. */
    private static final long MIN_FREE_BYTES = 600L << 20;
    /** Nor is one more for a further portal into the same dimension; not at all where the driver does not tell. */
    private static final long MIN_FREE_FURTHER = 1200L << 20;

    final ShaderPack pack;
    final ProgramSet programs;
    final String dimension;
    @Nullable
    PackPipeline pipeline;
    private final long began = System.nanoTime();
    private int longestStep;
    @Nullable
    private CompletableFuture<List<ProgramWarmup.Key>> texts;
    @Nullable
    private CompletableFuture<PackPipeline.Analysis> analysis;
    /** The next of {@link PackPipeline#REQUESTS} on its way, once ready. */
    @Nullable
    private CompletableFuture<List<ProgramWarmup.Key>> late;
    private boolean lateStarted;
    private int started;
    private int loaded;
    /** How many of {@link PackPipeline#REQUESTS} are done, and how many must be before it is ready. */
    private int requests;
    private int asked;
    private boolean sized;
    boolean ready;
    boolean failed;
    /** The world it draws; its history, shadows and brightness are of that view. */
    java.lang.ref.WeakReference<net.minecraft.client.multiplayer.ClientLevel> level;
    /** Another pipeline of this dimension was there first. */
    boolean further;
    /** The late programs of one pipeline at a time: two of a dimension would wait for the same ones, and only one gets them. */
    @Nullable
    private static FarPipeline catchingUp;
    /** A portal there was open. */
    long wanted = System.nanoTime();
    /** The frame it last drew a world in: its history belongs to one view. */
    long drawnFrame = -1L;

    FarPipeline(ShaderPack pack, ProgramSet programs, String dimension, @Nullable net.minecraft.client.multiplayer.ClientLevel level) {
        this.level = new java.lang.ref.WeakReference<>(level);
        this.pack = pack;
        this.programs = programs;
        this.dimension = dimension;
    }

    /** The player's pipeline until now. */
    FarPipeline(PackPipeline pipeline, String dimension, @Nullable net.minecraft.client.multiplayer.ClientLevel level) {
        this(pipeline.pack, pipeline.programs, dimension, level);
        this.pipeline = pipeline;
        ready = true;
        sized = true;
        requests = 0; // those it has are skipped at once
    }

    /** Begun, not ready yet: no other is begun meanwhile. */
    boolean underWay() {
        return texts != null && !ready && !failed;
    }

    /** One frame's share of the work. */
    void prepare(@Nullable ToIntFunction<String> biomeIds, RenderTarget main) {
        if (failed) {
            return;
        }
        if (ready) {
            catchUp();
            return;
        }
        long start = System.nanoTime();
        try {
            step(biomeIds, main, start);
        } catch (RuntimeException e) {
            failed = true;
            LOGGER.warn("[{}] no pipeline of its own for {} behind portals", pack.name(), dimension, e);
            close();
        }
        longestStep = Math.max(longestStep, (int) ((System.nanoTime() - start) / 1_000_000L));
        if (ready) {
            LOGGER.info("[{}] pipeline for {} ready behind the portal after {} ms, longest step {} ms", pack.name(), dimension,
                    (System.nanoTime() - began) / 1_000_000L, longestStep);
        }
    }

    /** Programs the player's world only asked for later, such as those of a kind of mob or particle: one at a time. */
    void catchUp() {
        if (late == null) {
            if (catchingUp != null && catchingUp != this && catchingUp.late != null) {
                return;
            }
            if (requests >= PackPipeline.REQUESTS.size()) {
                return;
            }
            List<PackPipeline.Request> all = List.copyOf(PackPipeline.REQUESTS);
            while (requests < all.size() && pipeline.has(all.get(requests))) {
                requests++;
            }
            if (requests == all.size()) {
                return;
            }
            PackPipeline.Request request = all.get(requests);
            catchingUp = this;
            late = CompletableFuture.supplyAsync(() -> PackPipeline.warmKeys(pack, programs, request), Util.backgroundExecutor());
            return;
        }
        if (!late.isDone()) {
            return;
        }
        List<ProgramWarmup.Key> keys = late.join();
        if (!lateStarted) {
            lateStarted = true;
            keys.forEach(ProgramWarmup::start);
            return;
        }
        if (keys.stream().allMatch(ProgramWarmup::done)) {
            pipeline.fulfil(List.copyOf(PackPipeline.REQUESTS).get(requests++));
            ProgramWarmup.drop(keys);
            late = null;
            lateStarted = false;
        }
    }

    private void step(ToIntFunction<String> biomeIds, RenderTarget main, long start) {
        if (texts == null) {
            long free = VideoMemory.availableBytes();
            if (further ? free < MIN_FREE_FURTHER : free >= 0L && free < MIN_FREE_BYTES) {
                failed = true;
                if (further) {
                    LOGGER.info("[{}] {} MiB of video memory free: no further pipeline for {}, only the nearest portal there has its look",
                            pack.name(), free >> 20, dimension);
                    return;
                }
                LOGGER.info("[{}] only {} MiB of video memory free: {} is drawn with the player's world's programs behind portals",
                        pack.name(), free >> 20, dimension);
                return;
            }
            List<PackPipeline.Request> wantedPrograms = List.copyOf(PackPipeline.REQUESTS);
            asked = wantedPrograms.size();
            boolean computes = PackPipelines.customImagesActive();
            com.NiceMan9018.AetherionCore.aetherion_core.shader.ShaderPackManager.prepareMaterials(dimension);
            analysis = CompletableFuture.supplyAsync(() -> PackPipeline.Analysis.of(pack, programs, new UniformValues(), biomeIds),
                    Util.backgroundExecutor());
            texts = CompletableFuture.supplyAsync(() -> PackPipeline.warmKeys(pack, programs, wantedPrograms, computes),
                    Util.backgroundExecutor());
            return;
        }
        if (!texts.isDone() || !analysis.isDone()) {
            return;
        }
        List<ProgramWarmup.Key> keys = texts.join();
        while (started < keys.size()) {
            ProgramWarmup.start(keys.get(started++));
            if (!ProgramWarmup.parallel() || System.nanoTime() - start > BUDGET_NANOS) {
                return;
            }
        }
        if (pipeline == null) {
            for (ProgramWarmup.Key key : keys) {
                if (!ProgramWarmup.done(key)) {
                    return;
                }
            }
            while (loaded < keys.size()) {
                ProgramWarmup.load(keys.get(loaded++));
                if (System.nanoTime() - start > BUDGET_NANOS) {
                    return;
                }
            }
            pipeline = new PackPipeline(pack, programs, analysis.join());
            return;
        }
        if (!sized) {
            sized = true;
            pipeline.allocate(main);
            return;
        }
        List<PackPipeline.Request> all = List.copyOf(PackPipeline.REQUESTS);
        while (requests < asked) { // what was added since is for catchUp
            pipeline.fulfil(all.get(requests++));
            if (System.nanoTime() - start > BUDGET_NANOS) {
                return;
            }
        }
        ready = true;
        ProgramWarmup.drop(keys);
        texts = null;
        analysis = null;
    }

    void close() {
        if (pipeline != null) {
            pipeline.close();
            pipeline = null;
        } else if (analysis != null) {
            analysis.thenAccept(unused -> unused.images().values().forEach(com.mojang.blaze3d.platform.NativeImage::close));
        }
        analysis = null;
        late = null;
        ready = false;
    }
}
