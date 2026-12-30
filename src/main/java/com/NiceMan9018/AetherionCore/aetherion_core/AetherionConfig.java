package com.NiceMan9018.AetherionCore.aetherion_core;

import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.fml.event.config.ModConfigEvent;
import net.neoforged.neoforge.common.ModConfigSpec;

/**
 * Client settings ({@code config/aetherion_core-client.toml}). The renderer reads the cached static
 * fields every frame, so they are plain volatile fields refreshed on load, reload and change.
 */
@EventBusSubscriber(modid = Aetherion_core.MODID, bus = EventBusSubscriber.Bus.MOD)
public final class AetherionConfig {
    private static final ModConfigSpec.Builder BUILDER = new ModConfigSpec.Builder();

    private static final ModConfigSpec.BooleanValue TERRAIN_RENDERER = BUILDER
            .comment("Draw terrain with Aetherion's renderer instead of vanilla's.")
            .define("terrainRenderer", true);
    private static final ModConfigSpec.BooleanValue OCCLUSION_CULLING = BUILDER
            .comment("Skip chunk sections that are hidden behind solid terrain (cave/occlusion culling).")
            .define("occlusionCulling", true);
    private static final ModConfigSpec.BooleanValue FOG_CULLING = BUILDER
            .comment("Skip chunk sections that are completely hidden by fog.")
            .define("fogCulling", true);
    private static final ModConfigSpec.BooleanValue FACE_CULLING = BUILDER
            .comment("Skip groups of block faces that point away from the camera.")
            .define("faceGroupCulling", true);
    private static final ModConfigSpec.BooleanValue ENTITY_CULLING = BUILDER
            .comment("Skip entities whose chunk sections are all hidden behind solid terrain.")
            .define("entityCulling", true);
    private static final ModConfigSpec.BooleanValue SIGHT_CULLING = BUILDER
            .comment("Skip mobs, chests, signs and the like that walls hide from view, found with sight lines on a thread of its own.")
            .define("sightlineCulling", true);
    private static final ModConfigSpec.BooleanValue DECORATION_CULLING = BUILDER
            .comment("Leave out the faces of items, item frames, paintings and signs that point away from you.")
            .define("decorationCulling", true);
    private static final ModConfigSpec.BooleanValue MAP_ATLAS = BUILDER
            .comment("Keep maps together in one large texture, so that a wall of maps is drawn at once.")
            .define("mapAtlas", true);
    private static final ModConfigSpec.BooleanValue SIGN_TEXT_CACHE = BUILDER
            .comment("Keep the finished letters of signs instead of building them again every frame. Turn off if a mod's moving text stands still.")
            .define("signTextCache", true);
    private static final ModConfigSpec.BooleanValue LEAF_CULLING = BUILDER
            .comment("Leave out leaf faces buried four or more blocks inside a canopy (the outside looks the same).")
            .define("leafCulling", true);
    private static final ModConfigSpec.BooleanValue ANIMATE_USED_ONLY = BUILDER
            .comment("Leave animated textures alone until something shows them. Turn off if a mod's texture stands still.")
            .define("animateUsedTexturesOnly", true);
    private static final ModConfigSpec.BooleanValue STREAMED_UPLOADS = BUILDER
            .comment("Entities, items, text and particles stream their vertices through one mapped buffer instead of a buffer upload per batch (OpenGL 4.5).")
            .define("streamedUploads", true);
    private static final ModConfigSpec.BooleanValue FAST_QUAD_WRITING = BUILDER
            .comment("Write item and block model quads straight into vertex buffers (same result, less work per vertex).")
            .define("fastQuadWriting", true);
    private static final ModConfigSpec.BooleanValue BATCH_ENTITIES = BUILDER
            .comment("Draw mobs together by texture instead of one after the other. Turn off if a mod's mob looks wrong.")
            .define("batchEntities", true);
    private static final ModConfigSpec.BooleanValue PARTICLE_OCCLUSION_CULLING = BUILDER
            .comment("Skip particles in chunk sections hidden behind solid terrain (needs Aetherion's terrain renderer).")
            .define("particleOcclusionCulling", true);
    private static final ModConfigSpec.BooleanValue TINY_PARTICLE_CULLING = BUILDER
            .comment("Skip particles that would be less than a pixel across on screen.")
            .define("tinyParticleCulling", true);
    private static final ModConfigSpec.BooleanValue FAST_PARTICLE_PHYSICS = BUILDER
            .comment("Answer particle block collision in open air the short way (same result as vanilla).")
            .define("fastParticlePhysics", true);
    private static final ModConfigSpec.IntValue PARTICLE_BUDGET = BUILDER
            .comment("At most this many particles are drawn each frame, the nearest first. 0 = no limit.")
            .defineInRange("particleBudget", 0, 0, 65536);
    private static final ModConfigSpec.IntValue PARTICLE_DISTANCE = BUILDER
            .comment("Particles farther than this many blocks from the camera are not drawn; see-through ones fade out before it. 0 = no limit.")
            .defineInRange("particleDistance", 0, 0, 256);
    private static final ModConfigSpec.IntValue BUILD_THREADS = BUILDER
            .comment("Threads that build chunk meshes. 0 picks a value from the CPU core count.")
            .defineInRange("chunkBuildThreads", 0, 0, 16);
    private static final ModConfigSpec.BooleanValue FORCE_COMPAT_BACKEND = BUILDER
            .comment("Use the OpenGL 3.3 backend even when OpenGL 4.5 is available (for testing).")
            .define("forceCompatibilityBackend", false);

    static {
        // Read before the window opens, by early.DriverRecognition straight from the file.
        BUILDER.comment("NVIDIA on Windows: let the driver recognise the game as Minecraft, which shows frames faster. Needs a restart.").define("nvidiaMinecraftProfile", true);
        BUILDER.comment("AMD on Windows: keep the driver from recognising the game as Minecraft, which breaks terrain in drivers from 25.10.2 on. Needs a restart.").define("hideMinecraftFromAmdDriver", true);
    }

    private static final ModConfigSpec.ConfigValue<String> SHADER_PACK = BUILDER
            .comment("Shader pack to load from the shaderpacks folder (file or folder name). Empty = none.")
            .define("shaderPack", "");

    private static final ModConfigSpec.BooleanValue REPORT_AS_IRIS = BUILDER
            .comment("Tell shader packs they run under Iris (IS_IRIS, IRIS_VERSION), so they take their Iris code paths.")
            .define("reportAsIris", true);
    private static final ModConfigSpec.IntValue SHADOW_RESOLUTION = BUILDER
            .comment("Shadow map size for shader packs, in texels (512, 1024, 2048 or 4096). 0 keeps the pack's own setting.")
            .defineInRange("shadowResolution", 0, 0, 4096);
    private static final ModConfigSpec.IntValue SHADOW_DISTANCE_CAP = BUILDER
            .comment("Upper limit on a shader pack's shadow distance, in chunks (2 to 16). 0 keeps the pack's own distance.")
            .defineInRange("shadowDistanceCap", 0, 0, 16);
    private static final ModConfigSpec.IntValue SHADER_RENDER_SCALE = BUILDER
            .comment("With a shader pack: the world is drawn at this percentage of the window size (50 to 100) and stretched to fit.")
            .defineInRange("shaderRenderScale", 100, 50, 100);
    private static final ModConfigSpec.IntValue PORTAL_RENDER_SCALE = BUILDER
            .comment("Portals draw the world behind them at this percentage of the window size (50 to 100).")
            .defineInRange("portalRenderScale", 100, 50, 100);
    private static final ModConfigSpec.IntValue PORTAL_DISTANCE_CAP = BUILDER
            .comment("Upper limit on how far a portal draws the world behind it, in chunks (2 to 32). 0 = no limit.")
            .defineInRange("portalRenderDistanceCap", 0, 0, 32);

    public static final ModConfigSpec SPEC = BUILDER.build();

    public static volatile boolean terrainRenderer = true;
    public static volatile boolean occlusionCulling = true;
    public static volatile boolean fogCulling = true;
    public static volatile boolean faceCulling = true;
    public static volatile boolean entityCulling = true;
    public static volatile boolean sightCulling = true;
    public static volatile boolean decorationCulling = true;
    public static volatile boolean mapAtlas = true;
    public static volatile boolean signTextCache = true;
    public static volatile boolean leafCulling = true;
    public static volatile boolean animateUsedOnly = true;
    public static volatile boolean streamedUploads = true;
    public static volatile boolean fastQuadWriting = true;
    public static volatile boolean batchEntities = true;
    public static volatile boolean particleOcclusionCulling = true;
    public static volatile boolean tinyParticleCulling = true;
    public static volatile int particleBudget = 0;
    public static volatile boolean fastParticlePhysics = true;
    public static volatile int particleDistance = 0;
    public static volatile int buildThreads = 0;
    public static volatile boolean forceCompatBackend = false;
    public static volatile String shaderPack = "";
    public static volatile int shadowResolution = 0;
    public static volatile boolean reportAsIris = true;
    public static volatile int shadowDistanceCap = 0;
    public static volatile int portalDistanceCap = 0;
    public static volatile int shaderRenderScale = 100;
    public static volatile int portalRenderScale = 100;

    private AetherionConfig() {
    }

    @SubscribeEvent
    static void onLoad(ModConfigEvent.Loading event) {
        refresh(event);
    }

    @SubscribeEvent
    static void onReload(ModConfigEvent.Reloading event) {
        refresh(event);
    }

    private static void refresh(ModConfigEvent event) {
        if (event.getConfig().getSpec() != SPEC) {
            return;
        }
        terrainRenderer = TERRAIN_RENDERER.get();
        occlusionCulling = OCCLUSION_CULLING.get();
        fogCulling = FOG_CULLING.get();
        faceCulling = FACE_CULLING.get();
        entityCulling = ENTITY_CULLING.get();
        sightCulling = SIGHT_CULLING.get();
        decorationCulling = DECORATION_CULLING.get();
        mapAtlas = MAP_ATLAS.get();
        signTextCache = SIGN_TEXT_CACHE.get();
        leafCulling = LEAF_CULLING.get();
        animateUsedOnly = ANIMATE_USED_ONLY.get();
        streamedUploads = STREAMED_UPLOADS.get();
        fastQuadWriting = FAST_QUAD_WRITING.get();
        batchEntities = BATCH_ENTITIES.get();
        buildThreads = BUILD_THREADS.get();
        forceCompatBackend = FORCE_COMPAT_BACKEND.get();
        shaderPack = SHADER_PACK.get();
        shadowResolution = SHADOW_RESOLUTION.get();
        reportAsIris = REPORT_AS_IRIS.get();
        shadowDistanceCap = SHADOW_DISTANCE_CAP.get();
        portalDistanceCap = PORTAL_DISTANCE_CAP.get();
        particleDistance = PARTICLE_DISTANCE.get();
        particleBudget = PARTICLE_BUDGET.get();
        fastParticlePhysics = FAST_PARTICLE_PHYSICS.get();
        tinyParticleCulling = TINY_PARTICLE_CULLING.get();
        particleOcclusionCulling = PARTICLE_OCCLUSION_CULLING.get();
        shaderRenderScale = SHADER_RENDER_SCALE.get();
        portalRenderScale = PORTAL_RENDER_SCALE.get();
    }

    public static void setTerrainRenderer(boolean value) {
        terrainRenderer = value;
        save(TERRAIN_RENDERER, value);
    }

    public static void setOcclusionCulling(boolean value) {
        occlusionCulling = value;
        save(OCCLUSION_CULLING, value);
    }

    public static void setFogCulling(boolean value) {
        fogCulling = value;
        save(FOG_CULLING, value);
    }

    public static void setFaceCulling(boolean value) {
        faceCulling = value;
        save(FACE_CULLING, value);
    }

    public static void setEntityCulling(boolean value) {
        entityCulling = value;
        save(ENTITY_CULLING, value);
    }

    public static void setSightCulling(boolean value) {
        sightCulling = value;
        save(SIGHT_CULLING, value);
    }

    public static void setDecorationCulling(boolean value) {
        decorationCulling = value;
        save(DECORATION_CULLING, value);
    }

    public static void setMapAtlas(boolean value) {
        mapAtlas = value;
        save(MAP_ATLAS, value);
    }

    public static void setSignTextCache(boolean value) {
        signTextCache = value;
        save(SIGN_TEXT_CACHE, value);
    }

    public static void setLeafCulling(boolean value) {
        leafCulling = value;
        save(LEAF_CULLING, value);
    }

    public static void setAnimateUsedOnly(boolean value) {
        animateUsedOnly = value;
        save(ANIMATE_USED_ONLY, value);
    }

    public static void setStreamedUploads(boolean value) {
        streamedUploads = value;
        save(STREAMED_UPLOADS, value);
    }

    public static void setBatchEntities(boolean value) {
        batchEntities = value;
        save(BATCH_ENTITIES, value);
    }

    public static void setFastQuadWriting(boolean value) {
        fastQuadWriting = value;
        save(FAST_QUAD_WRITING, value);
    }

    public static void setBuildThreads(int value) {
        buildThreads = value;
        save(BUILD_THREADS, value);
    }

    public static void setForceCompatBackend(boolean value) {
        forceCompatBackend = value;
        save(FORCE_COMPAT_BACKEND, value);
    }

    public static void setShaderPack(String value) {
        shaderPack = value;
        save(SHADER_PACK, value);
    }

    public static void setReportAsIris(boolean value) {
        reportAsIris = value;
        save(REPORT_AS_IRIS, value);
    }

    public static void setShadowResolution(int value) {
        shadowResolution = value;
        save(SHADOW_RESOLUTION, value);
    }

    public static void setShadowDistanceCap(int value) {
        shadowDistanceCap = value;
        save(SHADOW_DISTANCE_CAP, value);
    }

    public static void setParticleOcclusionCulling(boolean value) {
        particleOcclusionCulling = value;
        save(PARTICLE_OCCLUSION_CULLING, value);
    }

    public static void setTinyParticleCulling(boolean value) {
        tinyParticleCulling = value;
        save(TINY_PARTICLE_CULLING, value);
    }

    public static void setFastParticlePhysics(boolean value) {
        fastParticlePhysics = value;
        save(FAST_PARTICLE_PHYSICS, value);
    }

    public static void setParticleBudget(int value) {
        particleBudget = value;
        save(PARTICLE_BUDGET, value);
    }

    public static void setParticleDistance(int value) {
        particleDistance = value;
        save(PARTICLE_DISTANCE, value);
    }

    public static void setPortalDistanceCap(int value) {
        portalDistanceCap = value;
        save(PORTAL_DISTANCE_CAP, value);
    }

    public static void setPortalRenderScale(int value) {
        portalRenderScale = value;
        save(PORTAL_RENDER_SCALE, value);
    }

    public static void setShaderRenderScale(int value) {
        shaderRenderScale = value;
        save(SHADER_RENDER_SCALE, value);
    }

    /** Persists a change, if the config file is loaded (it is not during early startup). */
    private static <T> void save(ModConfigSpec.ConfigValue<T> option, T value) {
        if (SPEC.isLoaded()) {
            option.set(value);
            option.save();
        }
    }
}
