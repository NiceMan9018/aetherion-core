package com.NiceMan9018.AetherionCore.aetherion_core.shader.pipeline;

import com.NiceMan9018.AetherionCore.aetherion_core.shader.glsl.GlslPatcher;
import com.NiceMan9018.AetherionCore.aetherion_core.debug.StageProfiler;
import com.NiceMan9018.AetherionCore.aetherion_core.shader.ParticleOrdering;
import com.NiceMan9018.AetherionCore.aetherion_core.shader.geometry.GbufferRouting;
import com.NiceMan9018.AetherionCore.aetherion_core.shader.geometry.RenderPhase;
import com.mojang.blaze3d.vertex.VertexFormat;
import java.nio.IntBuffer;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import net.minecraft.client.renderer.ShaderInstance;
import org.lwjgl.system.MemoryStack;
import com.NiceMan9018.AetherionCore.aetherion_core.shader.pack.ProgramNames;
import com.NiceMan9018.AetherionCore.aetherion_core.shader.pack.ProgramSet;
import com.NiceMan9018.AetherionCore.aetherion_core.shader.pack.ProgramSource;
import com.NiceMan9018.AetherionCore.aetherion_core.shader.pack.ShaderPack;
import com.NiceMan9018.AetherionCore.aetherion_core.shader.target.PackTargets;
import com.NiceMan9018.AetherionCore.aetherion_core.shader.target.ShadowDistances;
import com.NiceMan9018.AetherionCore.aetherion_core.shader.target.ShadowSettings;
import com.NiceMan9018.AetherionCore.aetherion_core.shader.target.ShadowTargets;
import com.NiceMan9018.AetherionCore.aetherion_core.chunk.TerrainLayer;
import com.NiceMan9018.AetherionCore.aetherion_core.chunk.TerrainRenderer;
import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import com.NiceMan9018.AetherionCore.aetherion_core.shader.target.TargetSettings;
import com.NiceMan9018.AetherionCore.aetherion_core.shader.uniform.CustomUniforms;
import com.NiceMan9018.AetherionCore.aetherion_core.shader.uniform.UniformValues;
import java.util.function.ToIntFunction;
import com.mojang.blaze3d.pipeline.RenderTarget;
import net.minecraft.client.Minecraft;
import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.logging.LogUtils;
import java.util.ArrayList;
import java.util.List;
import javax.annotation.Nullable;
import org.lwjgl.opengl.GL11C;
import org.lwjgl.opengl.GL20C;
import org.lwjgl.opengl.GL30C;
import org.slf4j.Logger;

/**
 * A pack's full-screen pipeline for one program set (Phase 4b.2): targets, and the
 * {@code prepare → deferred → composite → final} passes with the pack format's flip rules.
 * <p>
 * Until the pack draws geometry itself (4b.5), the scene comes from the forward renderer: its
 * colour is copied into {@code colortex0} before {@code deferred} and again before {@code composite},
 * and what {@code deferred} leaves in {@code colortex0} is copied back so the translucent pass draws
 * over it. Render thread only.
 */
final class PackPipeline implements AutoCloseable {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final int[] DEFAULT_TARGETS = {0};
    static final int MAX_DRAW_BUFFERS = 8;

    final ShaderPack pack;
    final ProgramSet programs;
    private final PackTargets targets;
    private final FullscreenQuad quad = new FullscreenQuad();
    private final DimensionFlagPass flagPass = new DimensionFlagPass();
    private final PortalGbufferClear portalClear = new PortalGbufferClear();
    /** Draw buffer slot the geometry programs' dimension flag output uses (Phase 4b.6b). */
    static final int FLAG_SLOT = 7;
    /** Flag value geometry programs write now: 0, or the portal bit while a portal world is drawn. */
    int currentFlag;
    /**
     * The pack reads the dimension flag or the world arrays: it can light a portal world itself.
     * Otherwise a portal world without sky light gets {@link #PORTAL_SKY_LIGHT_FLOOR} (4b.6b).
     */
    final boolean multiWorld;
    /** Sky light coordinate floor (0–240) geometry programs apply now. */
    int minSkyLight;
    static final int PORTAL_SKY_LIGHT_FLOOR = 12 * 16;
    private final int passFramebuffer = GL30C.glGenFramebuffers();
    private final CenterDepthReader centerDepth = new CenterDepthReader();
    final DefaultTextures defaults = new DefaultTextures();
    /** The pack's custom uniforms for the player's world (stateful: smooth()). */
    final CustomUniforms custom;
    /** The pack's own images (texture.* and customTexture.* directives). */
    final PackTextureSet textures;
    /** The player's world's uniform values. */
    final UniformValues worldFrame;
    /**
     * The values geometry programs read: {@link #worldFrame}, or a portal world's while it is drawn
     * (Phase 4b.6). Full-screen passes always get the player's world's.
     */
    UniformValues frame;
    /** True when the pack has gbuffers programs: vanilla's world draws go through them (4b.5). */
    final boolean routing;
    private final int gbufferFramebuffer = GL30C.glGenFramebuffers();
    private final int[] gbufferAttached = new int[MAX_DRAW_BUFFERS];
    private int gbufferDepthAttachment;
    /** The depth buffer that is attached there. */
    private int gbufferDepth;
    /** (program name, vertex format) → instance; null value = failed, left to vanilla. */
    private final Map<String, PackShaderInstance> shaders = new HashMap<>();
    /** {@link #shadowShaderFor} by vanilla shader, for entities and for block entities; entries may be null (failed). */
    private final List<Map<ShaderInstance, PackShaderInstance>> shadowRoutes =
            List.of(new java.util.IdentityHashMap<>(), new java.util.IdentityHashMap<>());
    /** Vanilla shader → routed instance per phase (NO_ROUTE = left to vanilla); per-draw lookups. */
    private final Map<ShaderInstance, Object[]> routes = new java.util.IdentityHashMap<>();
    /**
     * The alpha test of the vanilla shader the current draw replaces (GbufferRouting.alphaCutoff), set
     * whenever a draw is routed; the pack program's injected test reads it in apply. -1 = none.
     */
    float drawAlphaCutoff = -1.0F;
    private static final Object NO_ROUTE = new Object();
    private final List<String> geometryFailures = new ArrayList<>();
    private final List<PackProgram> prepare;
    private final List<PackProgram> deferred;
    private final List<PackProgram> composite;
    @Nullable
    private final PackProgram finalProgram;
    private int attachedTargets;
    /**
     * Compute programs by pass ({@code setup}, {@code shadow}, {@code shadowcomp}, {@code composite2}, ...),
     * in pipeline order; empty when the context has no compute shaders or custom images are off.
     */
    final Map<String, List<PackComputeProgram>> computes = new java.util.LinkedHashMap<>();
    /** The pack's custom images (the same object {@link #textures} binds from). */
    final PackImageSet images;
    /** The pack's shader storage buffers. */
    final PackBufferSet buffers;
    /** Whether passes need memory barriers between them (the pack has images or buffers). */
    private final boolean barriers;
    /** Setup programs ran (once per pipeline, at its first frame). */
    boolean setupDone;
    /** Size the {@code shadow}/{@code shadowcomp} computes are dispatched for when they give no work groups. */
    private final int shadowResolution;
    /** Distant Horizons' terrain (IP.6); null without {@code dh_terrain}, or when it does not compile. */
    @Nullable
    final DhTerrainPass dhTerrain;
    /** DH's water; null without {@link #dhTerrain}, or when its program does not compile. */
    @Nullable
    final DhTerrainPass dhWater;
    /** DH's terrain in the shadow maps; null unless the pack asks for it ({@code dhShadow.enabled}, off by default as in Iris). */
    @Nullable
    final DhTerrainPass dhShadow;
    /** DH's clouds and beacon beams; null without {@link #dhTerrain}, or when its program does not compile. */
    @Nullable
    final DhTerrainPass dhBoxes;
    /** DH's clouds are wanted: {@code dhClouds}, else {@code clouds}. */
    final boolean dhClouds;
    @Nullable
    private final DhDepth dhDepth;
    /** Shadow maps; null when the program set has no shadow pass (Phase 4b.5d). */
    @Nullable
    private final ShadowTargets shadow;
    /** The shadow pass is drawing block entities (IP.5: {@code shadow_block}). */
    boolean shadowBlockEntities;
    /** Where this pack's particles go in the frame (IP.5). */
    final ParticleOrdering particleOrdering;
    /** The shadow maps hold this frame's shadow pass (else programs sample the defaults). */
    private boolean shadowDrawn;
    /** Vanilla draws in the shadow pass (entities, 4c.1): every routed shader is the pack's shadow program. */
    boolean inShadowPass;
    private final ShadowEntities shadowEntities = new ShadowEntities();
    /** Entities drawn into the shadow map in the last shadow pass (self-test). */
    int shadowEntityCount;
    /** The terrain renderer's shadow command rebuilds so far (4c.4; self-test). */
    int shadowRebuilds;
    /** Shadow passes run, and the last one's command count (self-test, F3). */
    int shadowPasses;
    int shadowCommands;
    private final Matrix4f shadowViewProjection = new Matrix4f();
    private int depthTextureId = -1;
    private boolean depthStencil;
    private int depthWidth;
    private int depthHeight;
    private int cachedDepthFormat;

    int compiled;
    final List<String> failed = new ArrayList<>();
    /** The newest GLSL version a full-screen program that failed asks for, when this context has only an older one; else 0. */
    int neededGlsl;
    private static final java.util.regex.Pattern GLSL_VERSION = java.util.regex.Pattern.compile("(?m)^\\s*#\\s*version\\s+(\\d+)");

    /** What is read out of the pack's texts for a pipeline: takes up to some hundred ms for a big pack, on any thread. */
    record Analysis(UniformValues values, boolean multiWorld, CustomUniforms custom, TargetSettings targets, ShadowSettings shadow,
                    Map<com.NiceMan9018.AetherionCore.aetherion_core.shader.pack.PackTextures.Texture, com.mojang.blaze3d.platform.NativeImage> images) {
        /** @param biomeIds id of a {@code BIOME_*} constant's biome in the current level, or -1 */
        static Analysis of(ShaderPack pack, ProgramSet programs, UniformValues values, ToIntFunction<String> biomeIds) {
            boolean multiWorld = programs.programs().values().stream().anyMatch(p -> {
                String text = p.vertex().text() + p.fragment().text();
                return text.contains("aetherion_dimension") || text.contains("aetherion_world");
            });
            return new Analysis(values, multiWorld, new CustomUniforms(pack.properties().all(), values, biomeIds),
                    TargetSettings.of(programs, pack.properties()), ShadowSettings.of(programs, pack.properties()),
                    PackTextureSet.decode(pack.textures()));
        }
    }

    PackPipeline(ShaderPack pack, ProgramSet programs, Analysis analysis) {
        UniformValues values = analysis.values;
        this.pack = pack;
        this.programs = programs;
        this.worldFrame = values;
        this.frame = values;
        routing = programs.programs().keySet().stream().anyMatch(ProgramNames::isGbuffers);
        particleOrdering = routing ? ParticleOrdering.of(pack.properties(),
                !programs.stage(ProgramNames.Stage.DEFERRED).isEmpty()) : ParticleOrdering.MIXED;
        multiWorld = analysis.multiWorld;
        applyConstants(programs, values);
        custom = analysis.custom;
        for (String warning : custom.warnings()) {
            LOGGER.warn("[{}] shaders.properties: {}", pack.name(), warning);
        }
        // Custom images and compute programs need GL 4.3 + texture clearing; without them the pack was
        // loaded without IRIS_FEATURE_CUSTOM_IMAGES and takes its own fallback paths.
        boolean computeCapable = PackPipelines.customImagesActive();
        images = computeCapable && !pack.images().isEmpty() ? new PackImageSet(pack.images(), pack.name()) : PackImageSet.NONE;
        textures = new PackTextureSet(pack.textures(), images, pack.name(), analysis.images);
        buffers = PackPipelines.storageBuffersActive() && !pack.buffers().isEmpty()
                ? new PackBufferSet(pack.buffers(), pack.name()) : PackBufferSet.NONE;
        barriers = !images.isEmpty() || !buffers.isEmpty();
        TargetSettings settings = analysis.targets;
        for (String warning : settings.warnings()) {
            LOGGER.warn("[{}] {}", pack.name(), warning);
        }
        targets = new PackTargets(settings);
        ShadowSettings shadowSettings = analysis.shadow;
        if (com.NiceMan9018.AetherionCore.aetherion_core.AetherionConfig.shadowResolution > 0) {
            // 8.1: also when the pack declares no shadowMapResolution (the consts were rewritten when it does).
            shadowSettings.resolution = com.NiceMan9018.AetherionCore.aetherion_core.AetherionConfig.shadowResolution;
        }
        for (String warning : shadowSettings.warnings) {
            LOGGER.warn("[{}] {}", pack.name(), warning);
        }
        shadow = shadowSettings.enabled && routing ? new ShadowTargets(shadowSettings) : null;
        shadowResolution = shadowSettings.resolution;
        if (computeCapable) {
            buildComputes();
        }
        DhDepth distantDepth = routing && programs.get("dh_terrain") != null ? new DhDepth() : null;
        dhTerrain = distantDepth != null ? buildDh(DhTerrainPass.Kind.SOLID, distantDepth) : null;
        if (distantDepth != null && dhTerrain == null) {
            distantDepth.close();
            distantDepth = null;
        }
        dhDepth = distantDepth;
        dhWater = dhTerrain != null ? buildDh(DhTerrainPass.Kind.WATER, distantDepth) : null;
        var dhSettings = com.NiceMan9018.AetherionCore.aetherion_core.shader.pack.DhSettings
                .of(pack.properties(), w -> LOGGER.warn("[{}] {}", pack.name(), w));
        dhClouds = dhSettings.clouds() != null ? dhSettings.clouds() : !"off".equals(pack.properties().get("clouds"));
        dhBoxes = dhTerrain != null ? buildDh(DhTerrainPass.Kind.BOXES, distantDepth) : null;
        dhShadow = dhTerrain != null && shadow != null && Boolean.TRUE.equals(dhSettings.shadow())
                ? buildDh(DhTerrainPass.Kind.SHADOW, distantDepth) : null;
        prepare = build(ProgramNames.Stage.PREPARE);
        deferred = build(ProgramNames.Stage.DEFERRED);
        composite = build(ProgramNames.Stage.COMPOSITE);
        List<PackProgram> finals = build(ProgramNames.Stage.FINAL);
        finalProgram = finals.isEmpty() ? null : finals.get(0);
        chooseCarrySwaps();
        LOGGER.info("[{}] pipeline for {}: {} programs compiled, {} failed (prepare {}, deferred {}, composite {}, final {}, "
                        + "compute {}, images {}, buffers {})",
                pack.name(), programs.folder().isEmpty() ? "<root>" : programs.folder(), compiled, failed.size(),
                prepare.size(), deferred.size(), composite.size(), finalProgram != null ? "yes" : "no",
                computes.values().stream().mapToInt(List::size).sum(), images.declared().all().size(),
                buffers.declared().all().size());
    }

    /** {@link PackTargets#swapOnCarry}: every full-screen pass that draws the target covers it all, and it always swaps sides. */
    private void chooseCarrySwaps() {
        TargetSettings settings = targets.settings();
        Arrays.fill(targets.swapOnCarry, true);
        for (int target = 0; target < TargetSettings.MAX_COLOR_TARGETS; target++) {
            if (settings.hasFlipOverride(target)) {
                targets.swapOnCarry[target] = false;
            }
        }
        List<PackProgram> all = new ArrayList<>(prepare);
        all.addAll(deferred);
        all.addAll(composite);
        for (PackProgram program : all) {
            boolean whole = !program.discards && settings.viewport(program.name) == null;
            TargetSettings.Color first = null;
            for (int target : program.drawTargets) {
                if (!PackProgram.isValidTarget(target)) {
                    continue;
                }
                TargetSettings.Color c = settings.color(target);
                first = first == null ? c : first; // the pass draws in its first target's size
                // Compared at one large size: equal scales, or equal fixed sizes.
                if (!whole || c.width(7680) != first.width(7680) || c.height(4320) != first.height(4320)) {
                    targets.swapOnCarry[target] = false;
                }
            }
        }
    }

    /** The {@code texture.<stage>.*} directive stage of a full-screen stage (final shares composite's). */
    private static String textureStage(ProgramNames.Stage stage) {
        return switch (stage) {
            case PREPARE -> "prepare";
            case DEFERRED -> "deferred";
            default -> "composite";
        };
    }

    private List<PackProgram> build(ProgramNames.Stage stage) {
        List<PackProgram> out = new ArrayList<>();
        for (ProgramSource source : programs.stage(stage)) {
            try {
                PackProgram program = new PackProgram(source, DEFAULT_TARGETS, maxGlslVersion(pack), pack.environment().defines(),
                        custom, textures, textureStage(stage), targets.settings().writtenBefore(programs, source.name()));
                if (program.drawTargets.length > MAX_DRAW_BUFFERS) {
                    program.close();
                    throw new IllegalStateException(source.name() + " writes " + program.drawTargets.length
                            + " targets; at most " + MAX_DRAW_BUFFERS + " are supported");
                }
                out.add(program);
                compiled++;
            } catch (IllegalStateException e) {
                failed.add(source.name());
                var version = GLSL_VERSION.matcher(source.fragment().text());
                if (version.find() && Integer.parseInt(version.group(1)) > maxGlslVersion(pack)) {
                    neededGlsl = Math.max(neededGlsl, Integer.parseInt(version.group(1)));
                }
                if (failed.size() <= 3) {
                    LOGGER.warn("[{}] {}", pack.name(), e.getMessage());
                } else if (failed.size() == 4) {
                    LOGGER.warn("[{}] more programs failed; not logging each", pack.name());
                }
            }
        }
        return out;
    }

    @Nullable
    private DhTerrainPass buildDh(DhTerrainPass.Kind kind, DhDepth depth) {
        ProgramSource source = programs.resolve(kind.program);
        if (source == null) {
            return null;
        }
        try {
            DhTerrainPass pass = new DhTerrainPass(this, source, depth, kind, kind == DhTerrainPass.Kind.SHADOW ? shadow : null);
            compiled++;
            return pass;
        } catch (IllegalStateException e) {
            failed.add(source.name());
            LOGGER.warn("[{}] no distant {}, {}: {}", pack.name(), kind.name().toLowerCase(java.util.Locale.ROOT), source.name(), e.getMessage());
            return null;
        }
    }

    private void buildComputes() {
        for (Map.Entry<String, List<com.NiceMan9018.AetherionCore.aetherion_core.shader.pack.ComputeSource>> entry
                : programs.computes().entrySet()) {
            List<PackComputeProgram> built = new ArrayList<>();
            for (var source : entry.getValue()) {
                try {
                    built.add(new PackComputeProgram(source, maxGlslVersion(pack), pack.environment().defines(), custom,
                            textures, computeTextureStage(entry.getKey()),
                            targets.settings().writtenBefore(programs, entry.getKey())));
                    compiled++;
                } catch (IllegalStateException e) {
                    failed.add(source.name());
                    if (failed.size() <= 3) {
                        LOGGER.warn("[{}] {}", pack.name(), e.getMessage());
                    }
                }
            }
            if (!built.isEmpty()) {
                computes.put(entry.getKey(), built);
            }
        }
    }

    /** The {@code texture.<stage>.*} stage a compute pass reads its pack textures from. */
    private static String computeTextureStage(String pass) {
        if (pass.equals("shadow")) {
            return "gbuffers";
        }
        if (pass.startsWith("shadowcomp")) {
            return "shadowcomp";
        }
        if (pass.equals("setup")) {
            return "setup";
        }
        ProgramNames.Stage stage = ProgramNames.stage(pass);
        return stage == null ? "composite" : textureStage(stage);
    }

    /**
     * Runs the compute programs of one pass, if it has any, for a pass of {@code width} x {@code height}.
     * The last dispatch is followed by a barrier, so the draws after it see what it wrote.
     */
    private void runComputes(String pass, int width, int height) {
        List<PackComputeProgram> list = computes.get(pass);
        if (list == null) {
            return;
        }
        String outerStage = StageProfiler.currentStage();
        StageProfiler.stage("compute " + pass);
        for (PackComputeProgram program : list) {
            program.dispatch(targets, defaults, shadowForSampling(), frame, custom, width, height);
        }
        PackComputeProgram.barrier();
        GlStateManager._glUseProgram(0);
        if (outerStage != null) {
            StageProfiler.stage(outerStage);
        }
    }

    /** MC_GLSL_VERSION from the pack's environment (the driver's GLSL version). */
    static int maxGlslVersion(ShaderPack pack) {
        try {
            return Integer.parseInt(pack.environment().defines().getOrDefault("MC_GLSL_VERSION", "330"));
        } catch (NumberFormatException e) {
            return 330;
        }
    }

    /** Pack constants the uniforms depend on ({@code const float sunPathRotation = ...;} and others). */
    static void applyConstants(ProgramSet programs, UniformValues values) {
        java.util.Map<String, Float> found = new java.util.HashMap<>();
        for (ProgramSource source : programs.programs().values()) {
            source.directives().consts().forEach((name, c) -> {
                float value = ShadowSettings.parseFloat(c.value(), Float.NaN);
                if (!Float.isNaN(value)) { // otherwise an expression: keep the default
                    found.putIfAbsent(name, value);
                }
            });
        }
        values.sunPathRotation = found.getOrDefault("sunPathRotation", 0.0F);
        float cap = com.NiceMan9018.AetherionCore.aetherion_core.AetherionConfig.shadowDistanceCap * 16.0F;
        values.shadowDistance = new com.NiceMan9018.AetherionCore.aetherion_core.shader.pack.ConstOverrides(0, cap)
                .shadowDistance(found.getOrDefault("shadowDistance", com.NiceMan9018.AetherionCore.aetherion_core.shader.pack.ConstOverrides.DEFAULT_SHADOW_DISTANCE));
        values.shadowIntervalSize = found.getOrDefault("shadowIntervalSize", 2.0F);
        values.shadowNearPlane = found.getOrDefault("shadowNearPlane", -100.05F);
        values.shadowFarPlane = found.getOrDefault("shadowFarPlane", 156.0F);
        values.eyeBrightnessHalflife = found.getOrDefault("eyeBrightnessHalflife", 10.0F);
        values.centerDepthHalflife = found.getOrDefault("centerDepthHalflife", 1.0F);
        values.wetnessHalflife = found.getOrDefault("wetnessHalflife", 600.0F);
        values.drynessHalflife = found.getOrDefault("drynessHalflife", 200.0F);
    }

    // ---- frame hooks ---------------------------------------------------------------------------

    /** Makes the screen-sized textures, which the first frame would. */
    void allocate(RenderTarget main) {
        targets.resize(main.width, main.height, depthFormat(main));
        main.bindWrite(false);
    }

    void beginLevel(RenderTarget main, UniformValues frame) {
        lastFrameMipmaps = mipmapGenerations - frameMipmapStart;
        frameMipmapStart = mipmapGenerations;
        int format = depthFormat(main);
        targets.resize(main.width, main.height, format);
        targets.prepareDhDepth();
        if (!images.isEmpty()) {
            images.resize(targets.width(), targets.height());
            images.clearForFrame();
        }
        if (!buffers.isEmpty()) {
            buffers.resize(targets.width(), targets.height());
            buffers.bindAll();
        }
        if (!setupDone) {
            setupDone = true;
            runComputes("setup", targets.width(), targets.height());
        }
        // Last frame's vanilla fog colour (this frame's is set up after this hook).
        targets.beginFrame(new float[]{frame.fogColor.x, frame.fogColor.y, frame.fogColor.z, 1.0F});
        Arrays.fill(gbufferAttached, -1);
        shadowDrawn = false;
        attachGbufferDepth(main, format);
        if (dhTerrain != null) {
            dhDepth.beginFrame(targets);
        }
        main.bindWrite(false);
        frame.centerDepth = centerDepth.latest(frame.centerDepth);
        frame.updateSmoothed();
        custom.update();
        runAll(prepare, "prepare", frame);
    }

    /** After the opaque world and the portals, before any particle. */
    void markPortals(RenderTarget main, int portals) {
        if (routing && portals > 0 && main.isStencilEnabled()) {
            // 4b.6b: the stencil marks the portals now; what is drawn after (the player's particles,
            // translucent terrain, weather) writes its own flag, 0, in front of them.
            flagPass.run(quad, targets.dimensionFlagTexture(), main.getDepthTextureId(), targets.width(),
                    targets.height(), portals);
            main.bindWrite(false);
        }
    }

    /** After the opaque world, the portals and the particles that belong with them, before translucents. */
    void afterOpaque(RenderTarget main, UniformValues frame) {
        // depthtex2 is the opaque world without the hand; the solid hand (4c.2) goes into depthtex0/1.
        if (targets.noHandDepthWanted()) {
            targets.copyDepthIn(main.frameBufferId, 2);
        }
        if (routing && !PackPipelines.drawingFar()) {
            HandPass.draw(false, worldFrame.modelView);
            main.bindWrite(false);
        }
        targets.copyDepthIn(main.frameBufferId, 1);
        if (dhDepth != null) {
            dhDepth.copySolid(targets);
            main.bindWrite(false);
        }
        if (deferred.isEmpty() && !hasComputes("deferred")) {
            return;
        }
        if (!routing) {
            targets.copyColorIn(main.frameBufferId, main.width, main.height, 0); // 4b.2 bridge
        }
        runAll(deferred, "deferred", frame);
        Arrays.fill(gbufferAttached, -1); // read sides may have flipped
        if (!routing) {
            targets.copyColorOut(0, main.frameBufferId, main.width, main.height);
        }
        main.bindWrite(false);
    }

    /** End of the world: composite and final, onto the main framebuffer. */
    void endLevel(RenderTarget main, UniformValues frame, int portals) {
        FramebufferBinding.restoreMain();
        if (routing && !PackPipelines.drawingFar()) {
            HandPass.draw(true, worldFrame.modelView); // a hand holding a translucent block (4c.2)
            main.bindWrite(false);
        }
        targets.wholeDepth = main.getDepthTextureId();
        centerDepth.request(quad, main.getDepthTextureId(), main.width, main.height);
        if (!routing) {
            targets.copyColorIn(main.frameBufferId, main.width, main.height, 0); // 4b.2 bridge
        }
        if (!routing && portals > 0 && main.isStencilEnabled()) {
            flagPass.run(quad, targets.dimensionFlagTexture(), main.getDepthTextureId(), targets.width(), targets.height(),
                    portals);
        }
        runAll(composite, "composite", frame);
        runComputes("final", targets.width(), targets.height());
        if (finalProgram == null) {
            targets.copyColorOut(0, main.frameBufferId, main.width, main.height);
            endFrame(main);
            return;
        }
        String outerStage = StageProfiler.currentStage();
        StageProfiler.stage("mipmaps");
        regenerateMipmaps(finalProgram);
        StageProfiler.stage("pass final");
        // The main colour without the main depth: the program may be reading that.
        GlStateManager._glBindFramebuffer(GL30C.GL_FRAMEBUFFER, passFramebuffer);
        for (int i = 0; i < Math.max(1, attachedTargets); i++) {
            GL30C.glFramebufferTexture2D(GL30C.GL_FRAMEBUFFER, GL30C.GL_COLOR_ATTACHMENT0 + i, GL11C.GL_TEXTURE_2D,
                    i == 0 ? main.getColorTextureId() : 0, 0);
        }
        attachedTargets = 0;
        GL20C.glDrawBuffers(GL30C.GL_COLOR_ATTACHMENT0);
        GL11C.glViewport(0, 0, main.width, main.height);
        beforePass();
        finalProgram.bind(targets, defaults, shadowForSampling(), frame, custom);
        quad.draw();
        finalProgram.bindings.releaseSamplers();
        GL30C.glFramebufferTexture2D(GL30C.GL_FRAMEBUFFER, GL30C.GL_COLOR_ATTACHMENT0, GL11C.GL_TEXTURE_2D, 0, 0);
        endFrame(main);
        if (outerStage != null) {
            StageProfiler.stage(outerStage);
        }
    }

    private void endFrame(RenderTarget main) {
        targets.wholeDepth = 0;
        targets.resetMipmapFilters();
        targets.carryOver();
        main.bindWrite(false);
    }

    /**
     * Before a full-screen pass: what the passes before wrote to images and buffers becomes visible to
     * it, and the buffers are bound again (other mods may have bound storage buffers meanwhile).
     */
    private void beforePass() {
        if (!barriers) {
            return;
        }
        org.lwjgl.opengl.GL42C.glMemoryBarrier(PackBufferSet.BARRIERS);
        if (!buffers.isEmpty()) {
            buffers.bindAll();
        }
    }

    /** Scene profile: each full-screen pass, its targets and their size, and the targets it has mipmapped first. */
    List<String> describePasses() {
        List<String> lines = new ArrayList<>();
        List<PackProgram> all = new ArrayList<>(prepare);
        all.addAll(deferred);
        all.addAll(composite);
        if (finalProgram != null) {
            all.add(finalProgram);
        }
        TargetSettings settings = targets.settings();
        for (PackProgram program : all) {
            StringBuilder line = new StringBuilder(program.name).append(':');
            for (int target : program.drawTargets) {
                if (PackProgram.isValidTarget(target) && targets.has(target)) {
                    TargetSettings.Color c = settings.color(target);
                    line.append(" colortex").append(target).append(' ').append(c.width(targets.width())).append('x')
                            .append(c.height(targets.height()));
                }
            }
            TargetSettings.Viewport viewport = settings.viewport(program.name);
            if (viewport != null) {
                line.append(" viewport ").append(viewport.scale());
            }
            line.append("; mipmapped first:");
            for (int target : program.mipmapTargets) {
                line.append(" colortex").append(target);
            }
            lines.add(line.toString());
        }
        return lines;
    }

    // ---- portal worlds (4b.6b) ------------------------------------------------------------------

    /**
     * Inside the caller's stencil mask: every G-buffer colour target back to its clear value, so
     * the portal world's sky pixels carry no data of the player's world (colortex0 gets the sky next).
     */
    void clearPortalPixels() {
        TargetSettings settings = targets.settings();
        List<Integer> clearable = new ArrayList<>();
        for (int target = 1; target < TargetSettings.MAX_COLOR_TARGETS; target++) {
            if (targets.has(target) && !settings.color(target).format.integer()) {
                clearable.add(target);
            }
        }
        RenderSystem.disableDepthTest();
        RenderSystem.depthMask(false);
        RenderSystem.disableBlend();
        for (int start = 0; start < clearable.size(); start += PortalGbufferClear.MAX_TARGETS) {
            int n = Math.min(PortalGbufferClear.MAX_TARGETS, clearable.size() - start);
            int[] batch = new int[n];
            float[] colors = new float[PortalGbufferClear.MAX_TARGETS * 4];
            for (int i = 0; i < n; i++) {
                batch[i] = clearable.get(start + i);
                System.arraycopy(settings.color(batch[i]).clearColor, 0, colors, i * 4, 4);
            }
            bindGbuffer(batch);
            portalClear.draw(quad, colors);
        }
        RenderSystem.enableDepthTest();
        RenderSystem.depthMask(true);
    }

    /** The dimension flag after the last frame, one byte per pixel, rows from the bottom (self-test). */
    int[] readFlag() {
        int width = targets.width();
        int height = targets.height();
        java.nio.ByteBuffer out = org.lwjgl.system.MemoryUtil.memAlloc(width * height);
        try {
            GlStateManager._bindTexture(targets.dimensionFlagTexture());
            GL11C.glPixelStorei(GL11C.GL_PACK_ALIGNMENT, 1);
            GL11C.glGetTexImage(GL11C.GL_TEXTURE_2D, 0, GL30C.GL_RED_INTEGER, GL11C.GL_UNSIGNED_BYTE, out);
            GL11C.glPixelStorei(GL11C.GL_PACK_ALIGNMENT, 4);
            GlStateManager._bindTexture(0);
            int[] flags = new int[width * height];
            for (int i = 0; i < flags.length; i++) {
                flags[i] = out.get(i) & 0xFF;
            }
            return flags;
        } finally {
            org.lwjgl.system.MemoryUtil.memFree(out);
        }
    }

    // ---- shadow pass (4b.5d) --------------------------------------------------------------------

    /**
     * The shadow pass: Aetherion's terrain from the shadow camera ({@code shadowModelView},
     * {@code shadowProjection}) with the pack's {@code shadow} program. Opaque layers first, then
     * {@code shadowtex1} takes a copy of the depth, then translucent terrain. Runs after the terrain
     * renderer's frame setup and before any terrain is drawn.
     */
    void renderShadows(TerrainRenderer terrain, Vec3 camera, float partialTick) {
        if (PackPipelines.drawingFar() && keepShadows(camera)) {
            return;
        }
        runComputes("shadow", shadowResolution, shadowResolution);
        drawShadows(terrain, camera, partialTick);
        // shadowcomp: after the shadow pass, reading what it wrote (Complementary/Bliss: voxel light spreading).
        for (int i = 0; i < 100 && !computes.isEmpty(); i++) {
            runComputes(i == 0 ? "shadowcomp" : "shadowcomp" + i, shadowResolution, shadowResolution);
        }
    }

    // The shadow map as last drawn, for keepShadows.
    private static final double KEEP_SHADOWS_DISTANCE_SQ = 1.0;
    private static final long KEEP_SHADOWS_NANOS = 100_000_000L;
    private final Matrix4f shadowsView = new Matrix4f();
    private final Matrix4f shadowsLight = new Matrix4f();
    @Nullable
    private Vec3 shadowsCamera;
    private long shadowsAt;
    /** Shadow passes left out because the last one still served (self-test). */
    int shadowPassesKept;

    /**
     * Behind a portal the shadow map is drawn every second frame. In between, its matrix is moved along with
     * the camera, so every shadow stays where it is in the world. Not for packs that fill anything else in
     * the shadow pass, nor when the view turned: the pass only draws what can shadow that view.
     */
    private boolean keepShadows(Vec3 camera) {
        Vec3 last = shadowsCamera;
        shadowsCamera = null; // the next one is drawn again, whatever this one does
        if (last != null && shadow != null && computes.isEmpty() && !barriers && !shadow.settings().voxelizes
                && last.distanceToSqr(camera) < KEEP_SHADOWS_DISTANCE_SQ
                && System.nanoTime() - shadowsAt < KEEP_SHADOWS_NANOS && shadowsView.equals(frame.modelView, 0.02F)) {
            frame.shadowModelView.set(shadowsLight).translate((float) (camera.x - last.x), (float) (camera.y - last.y),
                    (float) (camera.z - last.z));
            frame.shadowModelView.invert(frame.shadowModelViewInverse);
            shadowDrawn = true;
            shadowPassesKept++;
            return true;
        }
        shadowsCamera = camera;
        shadowsAt = System.nanoTime();
        shadowsView.set(frame.modelView);
        shadowsLight.set(frame.shadowModelView);
        return false;
    }

    private void drawShadows(TerrainRenderer terrain, Vec3 camera, float partialTick) {
        if (shadow == null) {
            return;
        }
        ShadowSettings settings = shadow.settings();
        // 9.2: the scene profile times the shadow pass's parts on their own (it runs inside vanilla's setup stage).
        String outerStage = StageProfiler.currentStage();
        StageProfiler.stage("shadow terrain");
        shadow.beginFrame();
        shadowViewProjection.set(frame.shadowProjection).mul(frame.shadowModelView);
        ShadowDistances distances = shadowDistances(settings, settings.distanceRenderMul);
        boolean viewCull = distances.view() && PackPipelines.shadowViewCulling;
        shadowCommands = terrain.prepareShadow(camera, shadowViewProjection, frame.shadowModelView,
                viewCull ? frame.modelView : null, viewCull ? frame.projection : null, distances.max(), distances.safe());
        shadowRebuilds = terrain.shadowRebuilds;
        frame.renderStage = 0;
        RenderSystem.enableDepthTest();
        RenderSystem.depthMask(true);
        RenderSystem.depthFunc(GL11C.GL_LEQUAL);
        if (settings.terrain) {
            drawDistantShadows(false, partialTick);
            for (TerrainLayer layer : new TerrainLayer[]{TerrainLayer.SOLID, TerrainLayer.CUTOUT_MIPPED,
                    TerrainLayer.CUTOUT, TerrainLayer.TRIPWIRE}) {
                drawShadowLayer(terrain, layer, camera);
            }
        }
        StageProfiler.stage("shadow entities");
        shadowEntityCount = shadowEntities.draw(this, settings, camera, partialTick, terrain);
        RenderSystem.enableDepthTest();
        RenderSystem.depthMask(true);
        StageProfiler.stage("shadow translucent");
        shadow.copyOpaqueDepth();
        if (settings.translucent) {
            drawDistantShadows(true, partialTick);
            drawShadowLayer(terrain, TerrainLayer.TRANSLUCENT, camera);
        }
        if (outerStage != null) {
            StageProfiler.stage(outerStage);
        }
        shadow.generateMipmaps();
        shadowDrawn = true;
        if (barriers) {
            // The world's programs read what the shadow pass wrote (voxel data).
            org.lwjgl.opengl.GL42C.glMemoryBarrier(PackBufferSet.BARRIERS);
            if (!buffers.isEmpty()) {
                buffers.bindAll();
            }
        }
        shadowPasses++;
    }

    /** DH.5: DH draws a second time, seen from the shadow camera, before the world's layer. */
    private void drawDistantShadows(boolean translucent, float partialTick) {
        if (dhShadow == null || !com.NiceMan9018.AetherionCore.aetherion_core.compat.dh.DhCompat.drawShadow(
                translucent, frame.shadowModelView, frame.shadowProjection, partialTick)) {
            return;
        }
        ProgramBindings.forgetTextures();
        RenderSystem.enableDepthTest();
        RenderSystem.depthMask(true);
        RenderSystem.depthFunc(GL11C.GL_LEQUAL);
        FramebufferBinding.afterPackDraw();
    }

    /** IP.4: the shadow pass's reach for a distance multiplier (terrain's, or the entities'). */
    ShadowDistances shadowDistances(ShadowSettings settings, float multiplier) {
        return ShadowDistances.of(settings.culling, settings.voxelizes, frame.shadowDistance, settings.voxelDistance,
                multiplier, Minecraft.getInstance().options.getEffectiveRenderDistance() * 16.0F);
    }

    private void drawShadowLayer(TerrainRenderer terrain, TerrainLayer layer, Vec3 camera) {
        PackShaderInstance shader = shadowShader(GbufferRouting.shadowProgram(layer.vanillaShader(), false), null,
                GbufferRouting.alphaCutoff(layer.vanillaShader()) > 0.0F);
        if (shader == null) {
            return;
        }
        RenderType type = TerrainLayer.packState(layer.renderType());
        type.setupRenderState();
        drawAlphaCutoff = GbufferRouting.alphaCutoff(layer.vanillaShader()); // leaf shadows keep their holes
        // The layer's renderStage, as in the main pass: packs that voxelize in the shadow pass (Complementary's
        // coloured lighting) only take blocks whose stage says terrain.
        frame.renderStage = GbufferRouting.stage(layer.vanillaShader(), com.NiceMan9018.AetherionCore.aetherion_core.shader.geometry.RenderPhase.NONE);
        terrain.drawShadowLayer(layer, camera, shader, frame.shadowModelView, frame.shadowProjection);
        frame.renderStage = 0;
        type.clearRenderState();
    }

    /** The pack's shadow program for a vanilla shader's draws (entities and block entities in the shadow pass, 4c.1). */
    @Nullable
    private ShaderInstance shadowShaderFor(ShaderInstance vanilla) {
        // Asked on every shadow-pass draw: looked up by the shader object, not a string built per call (5.3).
        Map<ShaderInstance, PackShaderInstance> known = shadowRoutes.get(shadowBlockEntities ? 1 : 0);
        PackShaderInstance instance = known.get(vanilla);
        if (instance == null && !known.containsKey(vanilla)) {
            instance = shadowShader(GbufferRouting.shadowProgram(vanilla.getName(), shadowBlockEntities), vanilla.getVertexFormat(), true);
            known.put(vanilla, instance);
        }
        return instance;
    }

    /**
     * @param format vanilla's vertex format, or null for Aetherion's extended terrain vertex
     * @return null when the pack has no such program, down its fallbacks, or it failed
     */
    @Nullable
    private PackShaderInstance shadowShader(String program, @Nullable VertexFormat format, boolean alphaTest) {
        ProgramSource source = programs.resolve(program);
        if (source == null) {
            return null;
        }
        // By the program found, so names that fall back to the same one share its instance.
        String key = key(source.name(), format, alphaTest);
        if (shaders.containsKey(key)) {
            return shaders.get(key);
        }
        REQUESTS.add(new Request(program, format, null, alphaTest));
        if (!alphaTest && PackShaderInstance.alwaysTests(pack, source)) {
            PackShaderInstance same = shadowShader(program, format, true);
            shaders.put(key, same);
            return same;
        }
        PackShaderInstance instance = null;
        try {
            instance = PackShaderInstance.create(this, source, format, true, alphaTest);
        } catch (IllegalStateException e) {
            geometryFailures.add(key);
            LOGGER.warn("[{}] {}", pack.name(), e.getMessage());
        }
        shaders.put(key, instance);
        return instance;
    }

    /** Whether block entities need draws of their own in the shadow pass: their program is not the entities'. */
    boolean separateShadowBlockEntities() {
        return programs.resolve("shadow_block") != programs.resolve("shadow_entities");
    }

    void bindShadow(int[] drawTargets) {
        if (shadow != null) {
            shadow.bindForDraw(drawTargets);
        }
    }

    /** The shadow maps for programs to sample, or null for the defaults (no shadow pass this frame). */
    @Nullable
    ShadowTargets shadowForSampling() {
        return shadowDrawn && frame == worldFrame ? shadow : null; // the shadow map is the player's world's
    }

    /** Self-test: sets {@code shadowEntities} as if the pack's properties said so; returns the previous value. */
    boolean setShadowEntities(boolean on) {
        if (shadow == null) {
            return false;
        }
        boolean was = shadow.settings().entities;
        shadow.settings().entities = on;
        return was;
    }

    /** Whether this pack has a shadow pass, and its resolution (self-test). */
    int shadowResolution() {
        return shadow == null ? 0 : shadow.resolution();
    }

    /** A whole shadow map as RGBA floats (index 0..7 = shadowcolor, -1/-2 = shadowtex0/1 in red; self-test). */
    @Nullable
    PackPipelines.TargetImage readShadow(int index) {
        if (shadow == null) {
            return null;
        }
        int texture = index >= 0 ? shadow.colorTexture(index) : shadow.depthTexture(-index - 1);
        if (texture == 0) {
            return null;
        }
        int size = shadow.resolution();
        java.nio.FloatBuffer out = org.lwjgl.system.MemoryUtil.memAllocFloat(size * size * 4);
        try {
            GlStateManager._bindTexture(texture);
            if (index >= 0) {
                GL11C.glGetTexImage(GL11C.GL_TEXTURE_2D, 0, GL11C.GL_RGBA, GL11C.GL_FLOAT, out);
            } else {
                java.nio.FloatBuffer depth = org.lwjgl.system.MemoryUtil.memAllocFloat(size * size);
                try {
                    GL11C.glGetTexImage(GL11C.GL_TEXTURE_2D, 0, GL11C.GL_DEPTH_COMPONENT, GL11C.GL_FLOAT, depth);
                    for (int i = 0; i < size * size; i++) {
                        out.put(i * 4, depth.get(i));
                    }
                } finally {
                    org.lwjgl.system.MemoryUtil.memFree(depth);
                }
            }
            GlStateManager._bindTexture(0);
            float[] data = new float[size * size * 4];
            out.get(0, data);
            return new PackPipelines.TargetImage(size, size, data);
        } finally {
            org.lwjgl.system.MemoryUtil.memFree(out);
        }
    }

    // ---- built ahead, for the world behind a portal ---------------------------------------------

    /**
     * A draw some pipeline had to find a program for: by vanilla shader and phase, or by program name in the
     * shadow pass. Another dimension's pipeline is going to be asked for much the same ones.
     */
    record Request(String shader, @Nullable VertexFormat format, @Nullable RenderPhase phase, boolean alphaTest) {
    }

    /** Every request so far, of any pack; starts with what any world needs. */
    static final java.util.Set<Request> REQUESTS = new java.util.LinkedHashSet<>();

    static {
        for (TerrainLayer layer : TerrainLayer.values()) {
            RenderPhase phase = switch (layer) {
                case TRANSLUCENT -> RenderPhase.TERRAIN_TRANSLUCENT;
                case TRIPWIRE -> RenderPhase.TRIPWIRE;
                default -> RenderPhase.TERRAIN_SOLID;
            };
            REQUESTS.add(new Request(layer.vanillaShader(), null, phase, false));
            REQUESTS.add(new Request(GbufferRouting.shadowProgram(layer.vanillaShader(), false), null, null,
                    GbufferRouting.alphaCutoff(layer.vanillaShader()) > 0.0F));
        }
        // The first mob over there, whatever kind it is.
        VertexFormat entity = com.mojang.blaze3d.vertex.DefaultVertexFormat.NEW_ENTITY;
        for (String shader : new String[]{"rendertype_entity_cutout_no_cull", "rendertype_entity_translucent", "rendertype_eyes"}) {
            REQUESTS.add(new Request(shader, entity, RenderPhase.ENTITIES, false));
            REQUESTS.add(new Request(shader, entity, RenderPhase.BLOCK_ENTITIES, false)); // the first chest or sign
        }
        REQUESTS.add(new Request("rendertype_entity_cutout_no_cull", entity, RenderPhase.HAND_SOLID, false));
        REQUESTS.add(new Request("shadow_entities", entity, null, true));
        REQUESTS.add(new Request("particle", com.mojang.blaze3d.vertex.DefaultVertexFormat.PARTICLE, RenderPhase.PARTICLES, false));
        // The outline of the first block looked at.
        REQUESTS.add(new Request("rendertype_lines", com.mojang.blaze3d.vertex.DefaultVertexFormat.POSITION_COLOR_NORMAL,
                RenderPhase.OUTLINE, false));
        REQUESTS.add(new Request("position", com.mojang.blaze3d.vertex.DefaultVertexFormat.POSITION, RenderPhase.SKY, false));
        REQUESTS.add(new Request("position_tex", com.mojang.blaze3d.vertex.DefaultVertexFormat.POSITION_TEX, RenderPhase.SKY, false));
        REQUESTS.add(new Request("position_color", com.mojang.blaze3d.vertex.DefaultVertexFormat.POSITION_COLOR, RenderPhase.SKY, false));
    }

    /** What a pipeline for {@code programs} compiles, patched; takes a while, any thread. */
    static List<ProgramWarmup.Key> warmKeys(ShaderPack pack, ProgramSet programs, List<Request> requests, boolean computes) {
        int glsl = maxGlslVersion(pack);
        Map<String, String> defines = pack.environment().defines();
        java.util.Set<ProgramWarmup.Key> keys = new java.util.LinkedHashSet<>();
        for (ProgramNames.Stage stage : new ProgramNames.Stage[]{ProgramNames.Stage.PREPARE, ProgramNames.Stage.DEFERRED,
                ProgramNames.Stage.COMPOSITE, ProgramNames.Stage.FINAL}) {
            for (ProgramSource source : programs.stage(stage)) {
                addKey(keys, () -> PackProgram.warmKey(source, DEFAULT_TARGETS, glsl, defines));
            }
        }
        if (computes) {
            programs.computes().values().forEach(list -> list.forEach(source ->
                    addKey(keys, () -> PackComputeProgram.warmKey(source, glsl, defines))));
        }
        if (programs.get("dh_terrain") != null) {
            for (DhTerrainPass.Kind kind : DhTerrainPass.Kind.values()) {
                ProgramSource source = programs.resolve(kind.program);
                if (source != null && source.geometry() == null) {
                    addKey(keys, () -> GeometryLinker.warmKey(source, glsl, defines, GlslPatcher.Geometry.forDistantHorizons(
                            kind == DhTerrainPass.Kind.BOXES ? GlslPatcher.DhVertices.GENERIC : GlslPatcher.DhVertices.TERRAIN)));
                }
            }
        }
        for (Request request : requests) {
            addKey(keys, () -> warmKey(pack, programs, request));
        }
        return List.copyOf(keys);
    }

    static List<ProgramWarmup.Key> warmKeys(ShaderPack pack, ProgramSet programs, Request request) {
        java.util.Set<ProgramWarmup.Key> keys = new java.util.LinkedHashSet<>();
        addKey(keys, () -> warmKey(pack, programs, request));
        return List.copyOf(keys);
    }

    /** Whether {@link #fulfil} would have nothing to do. */
    boolean has(Request request) {
        if (request.phase == null) {
            ProgramSource source = programs.resolve(request.shader);
            return shadow == null || source == null || shaders.containsKey(key(source.name(), request.format, request.alphaTest));
        }
        String program = GbufferRouting.program(request.shader, request.phase);
        return program == null || shaders.containsKey(key(program, request.format,
                request.format != null || GbufferRouting.alphaCutoff(request.shader) > 0.0F));
    }

    private static String key(String program, @Nullable VertexFormat format, boolean alphaTest) {
        return program + '|' + (format == null ? "aetherion_terrain" : format) + (alphaTest ? "" : "|no_test");
    }

    private static void addKey(java.util.Set<ProgramWarmup.Key> keys, java.util.function.Supplier<ProgramWarmup.Key> make) {
        try {
            ProgramWarmup.Key key = make.get();
            if (key != null) {
                keys.add(key);
            }
        } catch (RuntimeException e) {
            // Reported when the pipeline builds it.
        }
    }

    @Nullable
    static ProgramWarmup.Key warmKey(ShaderPack pack, ProgramSet programs, Request request) {
        if (request.phase == null) {
            ProgramSource source = programs.resolve(request.shader);
            return source == null ? null : PackShaderInstance.warmKey(pack, source, request.format, true, request.alphaTest);
        }
        String program = GbufferRouting.program(request.shader, request.phase);
        ProgramSource source = program == null ? null : programs.resolve(program);
        return source == null ? null : PackShaderInstance.warmKey(pack, source, request.format, false,
                request.format != null || GbufferRouting.alphaCutoff(request.shader) > 0.0F);
    }

    /** Makes the program for a request now. */
    void fulfil(Request request) {
        if (request.phase != null) {
            shaderFor(request.shader, request.format, request.phase);
        } else if (shadow != null && programs.resolve(request.shader) != null) {
            shadowShader(request.shader, request.format, request.alphaTest);
        }
    }

    // ---- geometry (4b.5) ------------------------------------------------------------------------

    /**
     * The pack program that draws a vanilla shader's geometry in the current phase, compiled for its
     * vertex format on first use. Null leaves the draw to vanilla (not routed, or it failed).
     */
    @Nullable
    ShaderInstance shaderFor(ShaderInstance vanilla, RenderPhase phase) {
        if (inShadowPass) {
            frame.renderStage = GbufferRouting.stage(vanilla.getName(), RenderPhase.ENTITIES);
            drawAlphaCutoff = GbufferRouting.alphaCutoff(vanilla.getName());
            return shadowShaderFor(vanilla);
        }
        Object[] byPhase = routes.computeIfAbsent(vanilla, v -> new Object[RenderPhase.values().length]);
        Object cached = byPhase[phase.ordinal()];
        if (cached == null) {
            ShaderInstance resolved = shaderFor(vanilla.getName(), vanilla.getVertexFormat(), phase);
            cached = resolved != null ? resolved : NO_ROUTE;
            byPhase[phase.ordinal()] = cached;
        }
        if (cached == NO_ROUTE) {
            return null;
        }
        frame.renderStage = RenderPhase.overridden(GbufferRouting.stage(vanilla.getName(), phase));
        drawAlphaCutoff = GbufferRouting.alphaCutoff(vanilla.getName());
        return (ShaderInstance) cached;
    }

    /** Aetherion's terrain (extended vertex) in the role of {@code vanillaShader}; null = not routed or failed. */
    @Nullable
    ShaderInstance terrainShaderFor(String vanillaShader, RenderPhase phase) {
        ShaderInstance shader = shaderFor(vanillaShader, null, phase);
        if (shader != null) {
            frame.renderStage = GbufferRouting.stage(vanillaShader, phase);
            drawAlphaCutoff = GbufferRouting.alphaCutoff(vanillaShader);
        }
        return shader;
    }

    /** @param format vanilla's vertex format, or null for Aetherion's extended terrain vertex */
    @Nullable
    private ShaderInstance shaderFor(String vanillaShader, @Nullable VertexFormat format, RenderPhase phase) {
        String program = GbufferRouting.program(vanillaShader, phase == RenderPhase.NONE && format == null
                ? RenderPhase.TERRAIN_SOLID : phase);
        if (program == null) {
            return null;
        }
        // Terrain layers without an alpha test get a program without `discard`, which would make the GPU
        // shade pixels before it knows whether they are hidden.
        boolean alphaTest = format != null || GbufferRouting.alphaCutoff(vanillaShader) > 0.0F;
        String key = key(program, format, alphaTest);
        if (shaders.containsKey(key)) {
            return shaders.get(key);
        }
        REQUESTS.add(new Request(vanillaShader, format, phase == RenderPhase.NONE ? RenderPhase.TERRAIN_SOLID : phase, false));
        ProgramSource source = programs.resolve(program);
        if (source == null) {
            source = FallbackProgram.source(program);
        }
        // Names that fall back to the same program share its instance: compiling it takes the driver as long again.
        String built = "=" + key(source.name(), format, alphaTest || PackShaderInstance.alwaysTests(pack, source));
        if (shaders.containsKey(built)) {
            PackShaderInstance same = shaders.get(built);
            shaders.put(key, same);
            return same;
        }
        PackShaderInstance instance = null;
        try {
            LOGGER.debug("[{}] {} in {} needs {}", pack.name(), vanillaShader, phase, key);
            instance = PackShaderInstance.create(this, source, format, false, alphaTest);
        } catch (IllegalStateException e) {
            geometryFailures.add(key);
            if (geometryFailures.size() <= 5) {
                LOGGER.warn("[{}] {}", pack.name(), e.getMessage());
            }
        }
        shaders.put(key, instance);
        shaders.put(built, instance);
        return instance;
    }

    /** Binds the G-buffer for a geometry program's targets: their read sides plus the main depth. */
    void bindGbuffer(int[] drawTargets) {
        bindGbuffer(drawTargets, false);
    }

    /** @param flag the program also writes the dimension flag, at draw buffer {@link #FLAG_SLOT} */
    void bindGbuffer(int[] drawTargets, boolean flag) {
        if (!FramebufferBinding.isBound(gbufferFramebuffer)) {
            GlStateManager._glBindFramebuffer(GL30C.GL_FRAMEBUFFER, gbufferFramebuffer);
        }
        int targetCount = Math.min(drawTargets.length, flag ? FLAG_SLOT : MAX_DRAW_BUFFERS);
        int count = flag ? FLAG_SLOT + 1 : targetCount;
        boolean changed = false;
        for (int i = 0; i < MAX_DRAW_BUFFERS; i++) {
            int target = i < targetCount ? drawTargets[i] : -1;
            int texture = flag && i == FLAG_SLOT ? targets.dimensionFlagTexture()
                    : target >= 0 && PackProgram.isValidTarget(target) && targets.has(target) ? targets.readTexture(target) : 0;
            if (gbufferAttached[i] != texture) {
                GL30C.glFramebufferTexture2D(GL30C.GL_FRAMEBUFFER, GL30C.GL_COLOR_ATTACHMENT0 + i, GL11C.GL_TEXTURE_2D,
                        texture, 0);
                gbufferAttached[i] = texture;
                changed = true;
            }
        }
        if (changed) {
            try (MemoryStack stack = MemoryStack.stackPush()) {
                IntBuffer buffers = stack.mallocInt(count);
                for (int i = 0; i < count; i++) {
                    buffers.put(i, gbufferAttached[i] != 0 ? GL30C.GL_COLOR_ATTACHMENT0 + i : GL11C.GL_NONE);
                }
                GL20C.glDrawBuffers(buffers);
            }
        }
        GL11C.glViewport(0, 0, targets.width(), targets.height());
    }

    /**
     * Attaches the main depth texture to the G-buffer framebuffer, every frame. Not cached by id: on a
     * window resize (or when it gains a stencil) Minecraft deletes its depth texture and makes a new
     * one, which the driver often gives the same id. Deleting a texture only detaches it from the
     * framebuffer bound at that moment, so ours kept the old, smaller texture and every draw was
     * clipped to the old size (terrain stuck in the bottom-left corner).
     */
    private void attachGbufferDepth(RenderTarget main, int format) {
        int depth = main.getDepthTextureId();
        int attachment = format == GL30C.GL_DEPTH24_STENCIL8 || format == GL30C.GL_DEPTH32F_STENCIL8
                ? GL30C.GL_DEPTH_STENCIL_ATTACHMENT : GL30C.GL_DEPTH_ATTACHMENT;
        GlStateManager._glBindFramebuffer(GL30C.GL_FRAMEBUFFER, gbufferFramebuffer);
        if (gbufferDepthAttachment != 0 && gbufferDepthAttachment != attachment) {
            GL30C.glFramebufferTexture2D(GL30C.GL_FRAMEBUFFER, gbufferDepthAttachment, GL11C.GL_TEXTURE_2D, 0, 0);
        }
        GL30C.glFramebufferTexture2D(GL30C.GL_FRAMEBUFFER, attachment, GL11C.GL_TEXTURE_2D, depth, 0);
        gbufferDepthAttachment = attachment;
        gbufferDepth = depth;
    }

    /** The game is about to delete this depth buffer: the G-buffer may not keep it alive. The next frame attaches the new one. */
    boolean letGoOfDepth(int depth) {
        if (!holdsDepth(depth)) {
            return false;
        }
        GlStateManager._glBindFramebuffer(GL30C.GL_FRAMEBUFFER, gbufferFramebuffer);
        GL30C.glFramebufferTexture2D(GL30C.GL_FRAMEBUFFER, gbufferDepthAttachment, GL11C.GL_TEXTURE_2D, 0, 0);
        gbufferDepthAttachment = 0;
        return true;
    }

    boolean holdsDepth(int depth) {
        return gbufferDepthAttachment != 0 && gbufferDepth == depth;
    }

    PackTargets targets() {
        return targets;
    }

    /** Geometry programs compiled so far / failed (keys "program|format"). */
    int geometryCompiled() {
        return (int) shaders.values().stream().filter(java.util.Objects::nonNull).distinct().count();
    }

    List<String> geometryFailures() {
        return geometryFailures;
    }

    /**
     * The passes of one stage ({@code prefix}, {@code prefix1} .. {@code prefix99}) in order; each
     * pass's compute programs run right before its fragment program, also for a pass that has none.
     */
    private void runAll(List<PackProgram> passes, String prefix, UniformValues frame) {
        if (passes.isEmpty() && !hasComputes(prefix)) {
            return;
        }
        String outerStage = StageProfiler.currentStage();
        if (!hasComputes(prefix)) {
            for (PackProgram program : passes) {
                run(program, frame);
            }
        } else {
            int next = 0;
            for (int i = 0; i < 100; i++) {
                String name = i == 0 ? prefix : prefix + i;
                runComputes(name, targets.width(), targets.height());
                if (next < passes.size() && passes.get(next).name.equals(name)) {
                    run(passes.get(next++), frame);
                }
            }
        }
        if (outerStage != null) {
            StageProfiler.stage(outerStage);
        }
    }

    /** Whether any pass of a stage ({@code composite}, {@code composite1}, ...) has compute programs. */
    private boolean hasComputes(String prefix) {
        if (computes.isEmpty()) {
            return false;
        }
        for (String pass : computes.keySet()) {
            if (pass.equals(prefix) || pass.startsWith(prefix) && pass.substring(prefix.length()).chars().allMatch(Character::isDigit)) {
                return true;
            }
        }
        return false;
    }

    private void run(PackProgram program, UniformValues frame) {
        StageProfiler.stage("mipmaps");
        regenerateMipmaps(program);
        StageProfiler.stage("pass " + program.name);
        GlStateManager._glBindFramebuffer(GL30C.GL_FRAMEBUFFER, passFramebuffer);
        int[] drawn = program.drawTargets;
        int count = 0;
        int width = targets.width();
        int height = targets.height();
        for (int target : drawn) {
            if (!PackProgram.isValidTarget(target) || !targets.has(target)) {
                continue;
            }
            if (count == 0) {
                TargetSettings.Color c = targets.settings().color(target);
                width = c.width(targets.width());
                height = c.height(targets.height());
            }
            GL30C.glFramebufferTexture2D(GL30C.GL_FRAMEBUFFER, GL30C.GL_COLOR_ATTACHMENT0 + count, GL11C.GL_TEXTURE_2D,
                    targets.writeTexture(target), 0);
            count++;
        }
        for (int i = count; i < attachedTargets; i++) {
            GL30C.glFramebufferTexture2D(GL30C.GL_FRAMEBUFFER, GL30C.GL_COLOR_ATTACHMENT0 + i, GL11C.GL_TEXTURE_2D, 0, 0);
        }
        attachedTargets = count;
        if (count == 0) {
            return;
        }
        GL20C.glDrawBuffers(PackProgram.drawBuffers(count));
        TargetSettings.Viewport viewport = targets.settings().viewport(program.name);
        if (viewport != null) {
            GL11C.glViewport(viewport.x(width), viewport.y(height), viewport.width(width), viewport.height(height));
        } else {
            GL11C.glViewport(0, 0, width, height);
        }
        beforePass();
        program.bind(targets, defaults, shadowForSampling(), frame, custom);
        quad.draw();
        program.bindings.releaseSamplers();

        TargetSettings settings = targets.settings();
        for (int target = 0; target < TargetSettings.MAX_COLOR_TARGETS; target++) {
            if (!targets.has(target)) {
                continue;
            }
            boolean written = contains(drawn, target);
            if (settings.flipsAfter(program.name, target, written)) {
                targets.flip(target);
            }
        }
    }

    static int mipmapGenerations;
    private int frameMipmapStart;
    /** Mipmap generations of the last whole frame (self-test). */
    int lastFrameMipmaps;

    private void regenerateMipmaps(PackProgram program) {
        if (PackPipelines.mipmapEveryReaderForTest) {
            for (int target = 0; target < TargetSettings.MAX_COLOR_TARGETS; target++) {
                if (targets.has(target) && targets.settings().color(target).mipmap && program.samplesColor(target)) {
                    targets.generateMipmaps(target);
                    mipmapGenerations++;
                }
            }
            return;
        }
        for (int target : program.mipmapTargets) {
            if (targets.has(target) && targets.settings().color(target).mipmap) {
                targets.generateMipmaps(target);
                mipmapGenerations++;
            }
        }
    }

    private static boolean contains(int[] values, int value) {
        for (int v : values) {
            if (v == value) {
                return true;
            }
        }
        return false;
    }

    /** A whole target's read side as RGBA floats, rows from the bottom (self-test; stalls, so never per frame). */
    @Nullable
    PackPipelines.TargetImage readImage(int target) {
        if (!targets.has(target)) {
            return null;
        }
        int width = targets.width();
        int height = targets.height();
        int framebuffer = GL30C.glGenFramebuffers();
        java.nio.FloatBuffer out = org.lwjgl.system.MemoryUtil.memAllocFloat(width * height * 4);
        try {
            GlStateManager._glBindFramebuffer(GL30C.GL_READ_FRAMEBUFFER, framebuffer);
            GL30C.glFramebufferTexture2D(GL30C.GL_READ_FRAMEBUFFER, GL30C.GL_COLOR_ATTACHMENT0, GL11C.GL_TEXTURE_2D,
                    targets.readTexture(target), 0);
            GL11C.glReadBuffer(GL30C.GL_COLOR_ATTACHMENT0);
            GL11C.glReadPixels(0, 0, width, height, GL11C.GL_RGBA, GL11C.GL_FLOAT, out);
            float[] data = new float[width * height * 4];
            out.get(data);
            return new PackPipelines.TargetImage(width, height, data);
        } finally {
            org.lwjgl.system.MemoryUtil.memFree(out);
            GlStateManager._glBindFramebuffer(GL30C.GL_READ_FRAMEBUFFER, 0);
            FramebufferBinding.delete(framebuffer);
            Minecraft.getInstance().getMainRenderTarget().bindWrite(true);
        }
    }

    /** One pixel of a target's read side, at fractions of the screen from the top-left (self-test; stalls). */
    @Nullable
    float[] readPixel(int target, float fx, float fy) {
        if (!targets.has(target)) {
            return null;
        }
        int framebuffer = GL30C.glGenFramebuffers();
        try (org.lwjgl.system.MemoryStack stack = org.lwjgl.system.MemoryStack.stackPush()) {
            GlStateManager._glBindFramebuffer(GL30C.GL_READ_FRAMEBUFFER, framebuffer);
            GL30C.glFramebufferTexture2D(GL30C.GL_READ_FRAMEBUFFER, GL30C.GL_COLOR_ATTACHMENT0, GL11C.GL_TEXTURE_2D,
                    targets.readTexture(target), 0);
            GL11C.glReadBuffer(GL30C.GL_COLOR_ATTACHMENT0);
            var out = stack.mallocFloat(4);
            int x = Math.min(targets.width() - 1, (int) (fx * targets.width()));
            int y = Math.min(targets.height() - 1, (int) ((1.0F - fy) * targets.height()));
            GL11C.glReadPixels(x, y, 1, 1, GL11C.GL_RGBA, GL11C.GL_FLOAT, out);
            return new float[]{out.get(0), out.get(1), out.get(2), out.get(3)};
        } finally {
            GlStateManager._glBindFramebuffer(GL30C.GL_READ_FRAMEBUFFER, 0);
            FramebufferBinding.delete(framebuffer);
            Minecraft.getInstance().getMainRenderTarget().bindWrite(true);
        }
    }

    /**
     * The main depth texture's sized format; queried again when the texture, its size or its stencil
     * changes (a new texture can reuse the old id, see {@link #attachGbufferDepth}).
     */
    private int depthFormat(RenderTarget main) {
        int id = main.getDepthTextureId();
        if (id != depthTextureId || main.width != depthWidth || main.height != depthHeight
                || main.isStencilEnabled() != depthStencil) {
            GlStateManager._bindTexture(id);
            cachedDepthFormat = GL11C.glGetTexLevelParameteri(GL11C.GL_TEXTURE_2D, 0, GL11C.GL_TEXTURE_INTERNAL_FORMAT);
            GlStateManager._bindTexture(0);
            depthTextureId = id;
            depthWidth = main.width;
            depthHeight = main.height;
            depthStencil = main.isStencilEnabled();
        }
        return cachedDepthFormat;
    }

    @Override
    public void close() {
        for (List<PackProgram> list : List.of(prepare, deferred, composite)) {
            list.forEach(PackProgram::close);
        }
        computes.values().forEach(list -> list.forEach(PackComputeProgram::close));
        computes.clear();
        if (finalProgram != null) {
            finalProgram.close();
        }
        new java.util.HashSet<>(shaders.values()).forEach(instance -> { // some are in there twice
            if (instance != null) {
                instance.close();
            }
        });
        shaders.clear();
        shadowRoutes.forEach(Map::clear);
        routes.clear();
        if (shadow != null) {
            shadow.close();
        }
        if (dhTerrain != null) {
            dhTerrain.close();
            dhDepth.close();
        }
        if (dhWater != null) {
            dhWater.close();
        }
        if (dhShadow != null) {
            dhShadow.close();
        }
        if (dhBoxes != null) {
            dhBoxes.close();
        }
        FramebufferBinding.delete(gbufferFramebuffer);
        targets.close();
        quad.close();
        flagPass.close();
        portalClear.close();
        shadowEntities.close();
        centerDepth.close();
        defaults.close();
        textures.close();
        buffers.close();
        FramebufferBinding.delete(passFramebuffer);
    }
}
