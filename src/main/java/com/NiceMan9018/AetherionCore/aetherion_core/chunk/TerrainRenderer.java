package com.NiceMan9018.AetherionCore.aetherion_core.chunk;

import com.NiceMan9018.AetherionCore.aetherion_core.chunk.compile.ColumnSnapshots;
import net.minecraft.world.level.ChunkPos;
import com.NiceMan9018.AetherionCore.aetherion_core.shader.TerrainLighting;
import com.NiceMan9018.AetherionCore.aetherion_core.material.MaterialTable;
import org.lwjgl.opengl.GL15C;
import org.lwjgl.opengl.GL31C;
import com.NiceMan9018.AetherionCore.aetherion_core.AetherionConfig;
import com.NiceMan9018.AetherionCore.aetherion_core.nativepack.NativePacks;
import com.NiceMan9018.AetherionCore.aetherion_core.shader.ShaderPackManager;
import com.NiceMan9018.AetherionCore.aetherion_core.chunk.compile.BuildTarget;
import com.NiceMan9018.AetherionCore.aetherion_core.chunk.compile.BuildTask;
import com.NiceMan9018.AetherionCore.aetherion_core.chunk.compile.MeshWorkerPool;
import com.NiceMan9018.AetherionCore.aetherion_core.chunk.compile.TranslucentOrder;
import com.NiceMan9018.AetherionCore.aetherion_core.chunk.graph.CameraSpace;
import com.NiceMan9018.AetherionCore.aetherion_core.chunk.graph.OcclusionGraph;
import com.NiceMan9018.AetherionCore.aetherion_core.chunk.graph.RegionGroups;
import com.NiceMan9018.AetherionCore.aetherion_core.chunk.graph.RenderRegion;
import com.NiceMan9018.AetherionCore.aetherion_core.chunk.graph.RenderSection;
import com.NiceMan9018.AetherionCore.aetherion_core.chunk.graph.SearchAhead;
import com.NiceMan9018.AetherionCore.aetherion_core.chunk.result.MeshResult;
import com.NiceMan9018.AetherionCore.aetherion_core.core.GlCapabilities;
import com.NiceMan9018.AetherionCore.aetherion_core.debug.TerrainProfiler;
import com.NiceMan9018.AetherionCore.aetherion_core.debug.TerrainProfiler.Stage;
import com.NiceMan9018.AetherionCore.aetherion_core.gpu.draw.TerrainGpu;
import com.NiceMan9018.AetherionCore.aetherion_core.gpu.vertex.TerrainFormat;
import com.NiceMan9018.AetherionCore.aetherion_core.mixin.accessor.FrustumInvoker;
import com.mojang.logging.LogUtils;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicInteger;
import javax.annotation.Nullable;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientChunkCache;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.chunk.RenderChunkRegion;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.server.level.ChunkTrackingView;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.client.ClientHooks;
import net.neoforged.neoforge.client.event.AddSectionGeometryEvent;
import org.joml.Matrix4f;
import org.lwjgl.opengl.GL11C;
import org.lwjgl.system.MemoryUtil;
import org.slf4j.Logger;

/**
 * Aetherion's terrain renderer for one world. Replaces vanilla's section graph, compile scheduling
 * and section drawing; vanilla still draws sky, entities, particles and everything else.
 *
 * <p>Per frame, on the render thread ({@link #beginFrame}):
 * <ol>
 *   <li>upload finished meshes from the workers (time-budgeted);</li>
 *   <li>occlusion graph search when the camera changes section or the world changed;</li>
 *   <li>per-section fog and frustum tests, giving the visible list;</li>
 *   <li>queue meshing for dirty sections, urgent first, then visible nearest first;</li>
 *   <li>re-sort nearby translucent sections if the camera moved;</li>
 *   <li>build draw commands, skipping face groups turned away from the camera.</li>
 * </ol>
 * Vanilla's {@code renderSectionLayer} calls then land in {@link #drawLayer}: one multi-draw per region.
 */
public final class TerrainRenderer implements BuildTarget, AutoCloseable {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final long UPLOAD_BUDGET_NANOS = 3_000_000L;
    /**
     * Work per frame grows with the time a frame takes, or a slow graphics card also loads slowly: at 24 FPS
     * the threads idled most of the time with a fixed number of sections per frame (Radeon 740M, 2026-12-29).
     * Uploads get an eighth of the frame, and each thread {@link #SECTIONS_PER_THREAD} sections for every
     * {@link #USUAL_FRAME_NANOS} of it, within limits, so a single long frame does not cause the next.
     */
    private static final long LONGEST_FRAME_NANOS = 50_000_000L;
    private static final long USUAL_FRAME_NANOS = 16_000_000L;
    private static final int SECTIONS_PER_THREAD = 3;
    /** Handing sections to the threads (copying their blocks) takes no longer than this per frame. */
    private static final long HAND_OUT_NANOS = 4_000_000L;
    /** More finished sections waiting than this many frames can upload: no new ones for now. */
    private static final int QUEUED_PER_THREAD = 48;
    private static final long GRAPH_REFRESH_NANOS = 50_000_000L;
    private static final int SEARCH_FRAMES = 4;
    private static final int MIN_SEARCH_CELLS = 4096;
    private static final int MAX_RESORTS_PER_FRAME = 32;
    private static final double NEIGHBOURS_REQUIRED_BEYOND_SQ = 24.0 * 24.0;
    public static final boolean CHECK_GL_ERRORS = Boolean.getBoolean("aetherion.selftest");

    @Nullable
    private static TerrainRenderer primary;

    private final Minecraft minecraft;
    private final ClientLevel level;
    private LevelRenderer levelRenderer;
    /** Goes up when the player's world is meshed again for new settings or another shader pack. */
    private static int settingsVersion;
    private final int builtForSettings = settingsVersion;
    /** The renderer of a secondary world that is about to become the player's, for {@link #create}. */
    @Nullable
    private static TerrainRenderer handedOver;
    /** Meshes kept when their world became the player's (Gateways' self-test). */
    public static int handOvers;
    private final TerrainGpu gpu;
    private final MeshWorkerPool workers;

    private final Long2ObjectOpenHashMap<RenderSection> sections = new Long2ObjectOpenHashMap<>();
    private final Long2ObjectOpenHashMap<RenderRegion> regions = new Long2ObjectOpenHashMap<>();
    private final OcclusionGraph graph = new OcclusionGraph();
    private final RegionGroups groups = new RegionGroups(0);
    private final RegionGroups groupsAhead = new RegionGroups(1);
    private final SearchAhead searchAhead = new SearchAhead(groupsAhead);
    /** Sections first built since terrain last settled ({@link #dropCutOff}). */
    private final ObjectArrayList<RenderSection> unconfirmed = new ObjectArrayList<>();
    private long lastFirstBuild;
    /** Loading pauses for moments (chunks still arriving), so it counts as settled only after this long. */
    private static final long SETTLED_NANOS = 1_000_000_000L;
    /** Self-test negative control: false keeps the meshes of cut-off sections, as before 2026-12-24. */
    public static volatile boolean dropUnreachable = true;
    private ObjectArrayList<RenderSection> reachable = new ObjectArrayList<>(8192);
    /** What the search under way has reached; becomes {@link #reachable} when it is complete. */
    private ObjectArrayList<RenderSection> reaching = new ObjectArrayList<>(8192);
    private boolean searching;
    /** That search is complete; what it found is being sorted by region. */
    private boolean grouping;
    /** The search under way started when the camera came into another section. */
    private boolean searchedFromNew;
    /** Places the last complete search looked at. */
    private int searchCells;
    private final ObjectArrayList<RenderSection> visible = new ObjectArrayList<>(8192);
    /** The regions of {@link #visible}, in its order. */
    private final ObjectArrayList<RenderRegion> visibleRegions = new ObjectArrayList<>();
    private final ColumnSnapshots snapshots = new ColumnSnapshots();
    /** Within one pass of {@link #schedule}: whether all chunks around a column are there (1) or not (0). */
    private final it.unimi.dsi.fastutil.longs.Long2ByteOpenHashMap settledColumns = new it.unimi.dsi.fastutil.longs.Long2ByteOpenHashMap();
    private final ObjectArrayList<RenderRegion> drawRegions = new ObjectArrayList<>(256);
    private final ObjectArrayList<RenderRegion> reachableRegions = new ObjectArrayList<>(512);
    // Shadow pass (Phase 4b.5d): regions with commands, and per region × layer the first command and count.
    private final ObjectArrayList<RenderRegion> shadowRegions = new ObjectArrayList<>(256);
    private int[] shadowFirst = new int[256 * TerrainLayer.COUNT];
    private int[] shadowCount = new int[256 * TerrainLayer.COUNT];
    private final IntArrayList shadowQuads = new IntArrayList();
    private final IntArrayList shadowStarts = new IntArrayList();
    /** Sections and region draws of the last shadow pass (self-test, F3). */
    public int shadowSections;
    /**
     * Shadow commands are reused (4c.4) while the geometry is unchanged, the camera stays within
     * {@link #SHADOW_SLACK}/2 of where they were built and the shadow view turned less than
     * {@link #SHADOW_TURN}: sections are culled against a frustum widened by the slack, so the
     * shadow map still gets everything it needs. That widening alone would draw 15-30 % more vertices
     * and up to twice the pixels, so the list is only one of candidates: {@link #selectShadow}
     * picks from it with the view as it is.
     */
    private static final float SHADOW_SLACK = 16.0F;
    private static final float SHADOW_TURN = 0.01F; // largest change of a rotation element, about 0.6°
    private int shadowBuiltVersion = -1;
    private final Vec3[] shadowBuiltCamera = {Vec3.ZERO};
    private final Matrix4f shadowBuiltView = new Matrix4f();
    private int shadowBuiltCommands;
    /** Shadow command lists built since the renderer started (the rest of the shadow passes reused one). */
    public int shadowRebuilds;
    public int shadowRegionDraws;
    /** 9.2: sections left out of the last shadow pass because their shadow cannot reach the camera's view. */
    public int shadowViewCulled;
    private final ShadowViewCull shadowViewCull = new ShadowViewCull();
    private int shadowWideCulled;
    // The candidates: per region its first section; per section its corner and, per layer, its first range.
    private final ObjectArrayList<RenderRegion> shadowCandidateRegions = new ObjectArrayList<>(256);
    private final IntArrayList shadowCandidateFirst = new IntArrayList();
    private final IntArrayList shadowCandidateCorners = new IntArrayList();
    private final IntArrayList shadowCandidateRanges = new IntArrayList();
    private final ObjectArrayList<RenderSection> shadowBlockEntityCandidates = new ObjectArrayList<>();
    private final IntArrayList shadowPicked = new IntArrayList();
    // What the commands were last picked for.
    private static final float SHADOW_PICK_TURN = 0.002F;
    private final ShadowViewCull shadowPickCull = new ShadowViewCull();
    private final Vec3[] shadowPickedCamera = {Vec3.ZERO};
    private final Matrix4f shadowPickedLight = new Matrix4f();
    private final Matrix4f shadowPickedView = new Matrix4f();
    private final Matrix4f shadowPickedProjection = new Matrix4f();
    private boolean shadowPickedForView;
    /** B13: the sections the shadow pass draws that have block entities; rebuilt with its commands. */
    private final ObjectArrayList<RenderSection> shadowBlockEntitySections = new ObjectArrayList<>();

    private final Object resultLock = new Object();
    private final ArrayDeque<MeshResult> results = new ArrayDeque<>();
    private final long created = System.nanoTime();
    private final int ringFullAtStart = com.NiceMan9018.AetherionCore.aetherion_core.gpu.buffer.DeviceArena.ringFull;
    private long lastLoaded = created;
    /** Between the last two frames, at most {@link #LONGEST_FRAME_NANOS}. */
    private long frameNanos;
    private long lastUploadStart;
    private long loadingNanos;
    private final it.unimi.dsi.fastutil.longs.LongArrayList loadingFrameTimes = new it.unimi.dsi.fastutil.longs.LongArrayList();
    private long waitedNanos;
    private long handOutNanos;
    private long longestHandOut;
    private int handOuts;
    private long loadedBytes;
    private int loadedSections;
    private int loadingFrames;
    private volatile boolean closed;
    private final AtomicInteger inFlight = new AtomicInteger();

    private int frame;
    private int cameraSectionX = Integer.MIN_VALUE;
    private int cameraSectionY;
    private int cameraSectionZ;
    private int lastRadius = -1;
    private boolean lastOcclusion;
    private boolean graphDirty = true;
    private long lastGraphSearch;

    /** Anything that changes which sections are visible or where their meshes live bumps this. */
    private int geometryVersion;
    /** The inputs of the last cull; when all match, last frame's visible list and commands are reused. */
    private final org.joml.Matrix4f lastFrustum = new org.joml.Matrix4f();
    private double lastCullX = Double.NaN;
    private double lastCullY;
    private double lastCullZ;
    private float lastCullEnd;
    private int lastFlags;
    private int lastCullVersion = -1;
    /** False once a scheduling pass found nothing buildable; set again when something could change that. */
    private boolean scheduleWork = true;
    private static final long CORNERS_WAIT_NANOS = 2_000_000_000L;
    /** Since when a chunk waits for a corner chunk only, and when the first of them has waited long enough (or 0). */
    private final it.unimi.dsi.fastutil.longs.Long2LongOpenHashMap cornersMissing = new it.unimi.dsi.fastutil.longs.Long2LongOpenHashMap();
    private long cornersDue;

    /** Fog of the current frame: culling input, and what secondary worlds draw with. */
    private final FogParams fog = new FogParams();
    /** Where this frame's distance culling ends, see {@link #setCullDistance}. */
    private boolean distanceCull;
    private float cullEnd;
    private boolean cullCylinder;
    private final FogParams vanillaFog = new FogParams();

    private long[] sortKeys = new long[1024];
    private long sortScratch;
    private long sortScratchBytes;

    public final Stats stats = new Stats();
    public int glErrors;

    /** Per-frame counters, shown on the F3 screen and read by the self-test. */
    public static final class Stats {
        /** Meshes given back, or never uploaded, because the search no longer reached their section. */
        public long droppedUnreachable;
        public int known;
        public int reachable;
        public int visible;
        public int frustumCulled;
        public int fogCulled;
        public int occlusionCulled;
        public long quadsDrawn;
        public long quadsSkippedByFaceCulling;
        public int regionDraws;
        /** Sub-draws (one per section and layer) inside the multi-draw calls, last frame. */
        public int commandsDrawn;
        public int commands;
        public int uploads;
        public int resorts;
        public long builtTotal;
        public long graphSearches;
        /** Entities that passed the frustum test but sit only in sections the occlusion search did not reach (7.4). */
        public int entitiesOccluded;
        /** Hidden by walls in sections that are in view (sight lines). */
        public int entitiesBehindWalls;
        public int blockEntitiesBehindWalls;
    }

    /** Stamp of the last occlusion search, as written into {@link RenderSection#searchStamp}. */
    private long searchStamp = -1L;
    /** The stamp given out last; the search it belongs to may still be under way or given up. */
    private long lastStamp = -1L;

    /** True when the last occlusion search reached this section. */
    public boolean reached(RenderSection section) {
        return section.searchStamp >= searchStamp;
    }

    /** Entity ids hidden by {@link #entityBehindWalls} this frame (self-test). */
    public final it.unimi.dsi.fastutil.ints.IntOpenHashSet behindWallsIds = new it.unimi.dsi.fastutil.ints.IntOpenHashSet();
    /** Entity ids hidden by {@link #entityOccluded} this frame (self-test). */
    public final it.unimi.dsi.fastutil.ints.IntOpenHashSet occludedEntityIds = new it.unimi.dsi.fastutil.ints.IntOpenHashSet();

    private TerrainRenderer(Minecraft minecraft, ClientLevel level, LevelRenderer levelRenderer, GlCapabilities.Tier tier,
                            boolean extended) {
        this.minecraft = minecraft;
        this.level = level;
        this.levelRenderer = levelRenderer;
        this.gpu = new TerrainGpu(tier, extended);
        this.workers = MeshWorkerPool.get(AetherionConfig.buildThreads);
    }

    /** Created although "Terrain Renderer" was off, because a shader pack draws the world (4c.3). */
    private boolean forcedByPack;

    public boolean forcedByPack() {
        return forcedByPack;
    }

    /** Whether {@link #create} is going to return a renderer for this world, unless it fails to start. */
    public static boolean expected(ClientLevel level) {
        return (AetherionConfig.terrainRenderer || ShaderPackManager.drawsGeometry(level) || NativePacks.isActive())
                && GlCapabilities.detect() != GlCapabilities.Tier.NONE;
    }

    /** Builds a renderer for the player's world, or returns null when the GPU or config rules it out. */
    @Nullable
    public static TerrainRenderer create(Minecraft minecraft, ClientLevel level, LevelRenderer levelRenderer) {
        // Phase 4b.5b: while a shader pack draws the world, meshes carry the extended vertex and the
        // pack's block.properties ids; its gbuffers programs draw them. Entity/item ids too (4b.5c).
        int materials = MaterialTable.fingerprint() * 31 + TerrainLighting.fingerprint();
        boolean extended = ShaderPackManager.installMaterials(level);
        boolean sameMaterials = materials == MaterialTable.fingerprint() * 31 + TerrainLighting.fingerprint();
        if (!sameMaterials) {
            com.NiceMan9018.AetherionCore.aetherion_core.world.WorldContextManager.get().dropParkedTerrain();
        }
        TerrainRenderer kept = handedOver;
        handedOver = null;
        if (kept != null) {
            if (AetherionConfig.terrainRenderer && sameMaterials && kept.level == level && kept.gpu.extended == extended && kept.upToDate()) {
                kept.becomePrimary(levelRenderer);
                return kept;
            }
            kept.close();
        }
        // 4c.3: a pack that draws the world needs this renderer (block ids, tangents, the shadow pass),
        // so the "Terrain Renderer" setting applies only without one.
        if (!AetherionConfig.terrainRenderer && !extended && !NativePacks.isActive()) {
            return null;
        }
        boolean forced = !AetherionConfig.terrainRenderer;
        if (forced) {
            LOGGER.info("Terrain Renderer is off, but the shader pack draws the world: using Aetherion's renderer");
        }
        GlCapabilities.Tier tier = GlCapabilities.detect();
        if (tier == GlCapabilities.Tier.NONE) {
            LOGGER.warn("OpenGL 3.3 is not available ({}); using vanilla terrain rendering", GlCapabilities.describe());
            return null;
        }
        try {
            TerrainRenderer renderer = new TerrainRenderer(minecraft, level, levelRenderer, tier, extended);
            renderer.forcedByPack = forced;
            primary = renderer;
            LOGGER.info("Aetherion terrain renderer active: tier {} on {}{}", tier, GlCapabilities.describe(),
                    extended ? " (shader pack vertices)" : "");
            return renderer;
        } catch (RuntimeException e) {
            LOGGER.error("Could not start the Aetherion terrain renderer; using vanilla terrain rendering", e);
            return null;
        }
    }

    /**
     * Builds a renderer for a secondary world seen through a portal. Independent of the "Terrain Renderer"
     * setting (vanilla's renderer cannot draw a second world); null only when the GPU is below OpenGL 3.3.
     */
    @Nullable
    public static TerrainRenderer createSecondary(Minecraft minecraft, ClientLevel level, LevelRenderer levelRenderer,
                                                  boolean extended) {
        GlCapabilities.Tier tier = GlCapabilities.detect();
        if (tier == GlCapabilities.Tier.NONE) {
            return null;
        }
        return new TerrainRenderer(minecraft, level, levelRenderer, tier, extended);
    }

    /** The world this secondary renderer draws becomes the player's: its meshes stay. Call before {@link #create}. */
    public static void handOver(TerrainRenderer renderer) {
        if (handedOver != null) {
            handedOver.close();
        }
        handedOver = renderer;
    }

    public boolean draws(ClientLevel world) {
        return level == world;
    }

    /** The player leaves this world; its meshes may go on in the view back ({@link #becomeSecondary}). */
    public void leavePrimary() {
        if (primary == this) {
            primary = null;
        }
    }

    public void becomeSecondary(LevelRenderer renderer) {
        levelRenderer = renderer;
        sightGrid = null; // made again when it is the player's world
        limitedSince = lastTrim = System.nanoTime(); // all of it was in use until now
        for (RenderSection section : withGlobal) {
            renderer.updateGlobalBlockEntities(List.of(), section.globalBlockEntities);
        }
        graphDirty = true;
        scheduleWork = true;
        geometryVersion++;
    }

    // What a world behind a portal is meshed for: what shows through the opening, and some chunks around the exit.
    private static final int EXIT_CHUNKS = 4;
    private static final long UNSEEN_NANOS = 10_000_000_000L;
    private static final long TRIM_EVERY_NANOS = 1_000_000_000L;
    private boolean limited;
    /** The view through the opening, a little wider; null while the portal is not on screen. */
    @Nullable
    private Frustum opening;
    private boolean wholeWorld;
    private int exitX, exitY, exitZ;
    private long lastTrim;
    /** What a section's {@code lastWanted} says from before this is from an earlier time behind a portal. */
    private long limitedSince = System.nanoTime();
    /** The sections with block entities that are drawn from anywhere, such as beacons: a crossing need not look through all. */
    private final it.unimi.dsi.fastutil.objects.ReferenceOpenHashSet<RenderSection> withGlobal = new it.unimi.dsi.fastutil.objects.ReferenceOpenHashSet<>();
    /** The last search from a new place was for a portal not on screen and is not finished. */
    private boolean unseenSearch;
    /** Meshes given back because nobody could see them through the portal (self-test, F3). */
    public long unseenDropped;

    /**
     * Before {@link #beginFrame} of a world behind a portal.
     *
     * @param opening    what can be seen through the portal, with a margin; null when it is not on screen
     * @param exit       the middle of the portal's far end
     * @param wholeWorld the player is about to walk in: everything around is meshed
     */
    public void limitTo(@Nullable Frustum opening, Vec3 exit, boolean wholeWorld) {
        limited = true;
        this.opening = opening;
        this.wholeWorld = wholeWorld;
        exitX = SectionPos.posToSectionCoord(exit.x);
        exitY = SectionPos.posToSectionCoord(exit.y);
        exitZ = SectionPos.posToSectionCoord(exit.z);
        scheduleWork = true; // another part of the world may show now
    }

    private boolean wanted(RenderSection section) {
        if (!limited || wholeWorld || Math.abs(section.x - exitX) <= EXIT_CHUNKS && Math.abs(section.y - exitY) <= EXIT_CHUNKS
                && Math.abs(section.z - exitZ) <= EXIT_CHUNKS) {
            return true;
        }
        if (opening == null) {
            return false;
        }
        int x = section.originX(), y = section.originY(), z = section.originZ();
        return ((FrustumInvoker) opening).aetherion$cubeInFrustum(x, y, z, x + 16, y + 16, z + 16);
    }

    /** Gives back meshes that could not be seen through the portal for a while; they are built again when they can. */
    private void trimUnseen(long now) {
        if (!limited || now - lastTrim < TRIM_EVERY_NANOS) {
            return;
        }
        lastTrim = now;
        for (RenderSection section : sections.values()) {
            if (section.allocCount == 0) {
                continue;
            }
            if (section.lastWanted == 0L || section.lastWanted - limitedSince < 0L || wanted(section)) {
                section.lastWanted = now;
            } else if (now - section.lastWanted > UNSEEN_NANOS) {
                freeMesh(section);
                section.dirty = true;
                section.lastWanted = 0L;
                unseenDropped++;
            }
        }
    }

    /** {@link #beginFrame} for a portal that is near but not on screen: everything but the drawing. */
    public void prepareUnseen(Vec3 position, boolean occlusionAllowed, int radius) {
        beginFrame(position, null, occlusionAllowed, radius, fog);
    }

    private void becomePrimary(LevelRenderer renderer) {
        limited = false;
        opening = null;
        levelRenderer = renderer;
        for (RenderSection section : withGlobal) {
            renderer.updateGlobalBlockEntities(List.of(), section.globalBlockEntities);
        }
        graphDirty = true;
        scheduleWork = true;
        geometryVersion++;
        primary = this;
        handOvers++;
        LOGGER.info("Kept the terrain of {} ({} sections) for the player's world", level.dimension().location(), sections.size());
    }

    /** Settings or the shader pack changed: every mesh from before is out of date. */
    public static void settingsChanged() {
        settingsVersion++;
    }

    public boolean upToDate() {
        return builtForSettings == settingsVersion;
    }

    /** Times {@code LevelRenderer.allChanged} ran (8.1 self-test: Apply rebuilds chunks once). Render thread. */
    public static int allChangedCalls;

    /** The renderer drawing the player's world, if Aetherion's terrain renderer is on. */
    @Nullable
    public static TerrainRenderer primary() {
        return primary;
    }

    public GlCapabilities.Tier tier() {
        return gpu.tier;
    }

    public ClientLevel level() {
        return level;
    }

    // ================================================================== per frame

    /** The player's world: camera, fog and render distance come from vanilla. */
    public void beginFrame(Camera camera, Frustum frustum, boolean spectator) {
        // With the camera through a portal, this world is only seen through the opening: that is where the search starts.
        Vec3 origin = com.NiceMan9018.AetherionCore.aetherion_core.portal.PortalRenderer.searchOrigin(camera.getPosition());
        BlockPos eye = BlockPos.containing(origin);
        boolean eyeInSolid = (spectator || origin != camera.getPosition()) && level.getBlockState(eye).isSolidRender(level, eye);
        int radius = minecraft.options.getEffectiveRenderDistance();
        FogParams frameFog = vanillaFog.captureVanilla();
        beginFrame(camera.getPosition(), origin, frustum, !eyeInSolid, radius, frameFog);
        if (fillAtOnce) {
            fillAtOnce = false;
            fill(camera.getPosition(), origin, frustum, !eyeInSolid, radius, frameFog);
        }
        if (!awaited.isEmpty()) {
            showAwaited(camera.getPosition(), origin, frustum, !eyeInSolid, radius, frameFog);
        }
        // Through an opening the lines would start on the wrong side of it.
        boolean lines = AetherionConfig.sightCulling && lastOcclusion && origin == camera.getPosition();
        if (lines) {
            prepareSight(radius);
        }
        if (sightGrid != null) {
            sight.beginFrame(sightGrid, origin.x, origin.y, origin.z, lines);
        }
    }

    /** The longest a frame waits for {@link #showNextFrame}. */
    private static final long AWAIT_NANOS = 50_000_000L;
    private final ObjectArrayList<RenderSection> awaited = new ObjectArrayList<>();

    /**
     * The block at {@code pos} was just switched between drawn and left out: the next frame has it, rather than the one
     * after its section has been meshed. Without that a portal that gets its surface back is an empty frame for a moment.
     */
    public void showNextFrame(BlockPos pos) {
        RenderSection section = sections.get(SectionPos.asLong(pos));
        if (section != null && section.built && !awaited.contains(section)) {
            awaited.add(section);
        }
    }

    private void showAwaited(Vec3 position, Vec3 origin, Frustum frustum, boolean occlusionAllowed, int radius, FogParams frameFog) {
        long start = System.nanoTime();
        // Sections out of sight are not meshed now, and nobody would see it.
        awaited.removeIf(section -> section.removed || !visible.contains(section));
        while (awaited.stream().anyMatch(section -> !section.removed && section.shownVersion != section.version)
                && System.nanoTime() - start < AWAIT_NANOS) {
            java.util.concurrent.locks.LockSupport.parkNanos(100_000L);
            beginFrame(position, origin, frustum, occlusionAllowed, radius, frameFog);
        }
        awaited.clear();
    }

    /** The longest the first frame after a rebuild waits for its terrain. */
    private static final long FILL_NANOS = 250_000_000L;
    /** It ends early once nothing new has arrived for this long: longer than between two searches. */
    private static final long FILL_QUIET_NANOS = 60_000_000L;
    private boolean fillAtOnce;
    /** The draws of the last frame that waited for its terrain, right after waiting (self-test). */
    public static int filledCommands;

    /**
     * This renderer replaces one that was drawing the same world (another shader pack, other settings): its first
     * frame waits for what is in view. Without that it is a picture with no ground.
     */
    public void fillFirstFrame() {
        fillAtOnce = true;
    }

    private void fill(Vec3 position, Vec3 origin, Frustum frustum, boolean occlusionAllowed, int radius, FogParams frameFog) {
        long start = System.nanoTime();
        int before = gpu.commandCount();
        // Some sections in view may not be buildable yet (chunks at the edge): the wait ends when nothing new comes.
        long progress = start;
        int missing = Integer.MAX_VALUE;
        int inView = 0;
        for (long now = start; now - start < FILL_NANOS && now - progress < FILL_QUIET_NANOS; now = System.nanoTime()) {
            java.util.concurrent.locks.LockSupport.parkNanos(200_000L);
            beginFrame(position, origin, frustum, occlusionAllowed, radius, frameFog);
            int left = unbuiltVisible();
            if (left < missing || visible.size() > inView) {
                progress = now;
            }
            missing = Math.min(missing, left);
            inView = Math.max(inView, visible.size());
        }
        filledCommands = gpu.commandCount();
        LOGGER.info("Rebuilt the terrain in view in {} ms ({} sections, {} still missing, {} draws where there were {}, last new one after {} ms)",
                (System.nanoTime() - start) / 1_000_000L, visible.size(), unbuiltVisible(), filledCommands, before, (progress - start) / 1_000_000L);
    }

    /** The opaque blocks around the camera, only kept for the player's world and while they are used. */
    @Nullable
    private com.NiceMan9018.AetherionCore.aetherion_core.sight.SightGrid sightGrid;
    private int sightRadius;
    private final com.NiceMan9018.AetherionCore.aetherion_core.sight.SightCulling sight = new com.NiceMan9018.AetherionCore.aetherion_core.sight.SightCulling();

    private void prepareSight(int radius) {
        if (sightGrid != null && sightRadius == radius) {
            return;
        }
        sightRadius = radius;
        sightGrid = new com.NiceMan9018.AetherionCore.aetherion_core.sight.SightGrid(radius, level.getMinSection(), level.getSectionsCount());
        for (RenderSection section : sections.values()) {
            if (section.built) {
                sightGrid.put(section.x, section.y, section.z, section.opaque);
            }
        }
    }

    /** Walls hide this entity, though not the section it is in. Only for the player's own view of the world. */
    public boolean entityBehindWalls(net.minecraft.world.entity.Entity entity) {
        if (sightGrid == null || !mayHide(entity)) {
            return false;
        }
        net.minecraft.world.phys.AABB box = entity.getBoundingBoxForCulling();
        if (!sight.hidden((com.NiceMan9018.AetherionCore.aetherion_core.sight.SightTarget) entity, box.minX, box.minY, box.minZ, box.maxX, box.maxY, box.maxZ)) {
            return false;
        }
        stats.entitiesBehindWalls++;
        behindWallsIds.add(entity.getId());
        return true;
    }

    /** The same for a chest, sign or the like, by the box its renderer says it stays in. */
    public <E extends BlockEntity> boolean blockEntityBehindWalls(E blockEntity) {
        if (sightGrid == null || blockEntity instanceof net.minecraft.world.level.block.entity.TheEndPortalBlockEntity) {
            return false; // an End portal is where a companion mod draws its opening
        }
        net.minecraft.client.renderer.blockentity.BlockEntityRenderer<E> renderer = minecraft.getBlockEntityRenderDispatcher().getRenderer(blockEntity);
        if (renderer == null) {
            return false;
        }
        net.minecraft.world.phys.AABB box = renderer.getRenderBoundingBox(blockEntity);
        if (!sight.hidden((com.NiceMan9018.AetherionCore.aetherion_core.sight.SightTarget) blockEntity, box.minX, box.minY, box.minZ, box.maxX, box.maxY, box.maxZ)) {
            return false;
        }
        stats.blockEntitiesBehindWalls++;
        return true;
    }

    /**
     * One frame of work for any world.
     *
     * @param occlusionAllowed false when the camera is inside a solid block, where the occlusion graph
     *                         would hide everything
     */
    public void beginFrame(Vec3 position, @Nullable Frustum frustum, boolean occlusionAllowed, int radius, FogParams frameFog) {
        beginFrame(position, position, frustum, occlusionAllowed, radius, frameFog);
    }

    /** @param origin where the search for what can be seen starts, near {@code position} */
    private void beginFrame(Vec3 position, Vec3 origin, @Nullable Frustum frustum, boolean occlusionAllowed, int radius, FogParams frameFog) {
        frame++;
        gpu.beginFrame();
        if (frameFog != fog) {
            fog.set(frameFog);
        }
        setCullDistance(radius);
        stats.uploads = 0;
        stats.resorts = 0;
        stats.regionDraws = 0;
        stats.commandsDrawn = 0;
        stats.entitiesOccluded = 0;
        occludedEntityIds.clear();
        stats.entitiesBehindWalls = 0;
        stats.blockEntitiesBehindWalls = 0;
        behindWallsIds.clear();
        TerrainProfiler.begin(Stage.UPLOAD);
        uploadResults();
        TerrainProfiler.end(Stage.UPLOAD);

        int sx = SectionPos.posToSectionCoord(origin.x);
        int sy = SectionPos.posToSectionCoord(origin.y);
        int sz = SectionPos.posToSectionCoord(origin.z);
        boolean occlusion = AetherionConfig.occlusionCulling && minecraft.smartCull && occlusionAllowed;

        boolean columnChanged = sx != cameraSectionX || sz != cameraSectionZ;
        boolean moved = columnChanged || sy != cameraSectionY;
        if (columnChanged || radius != lastRadius) {
            prune(sx, sz, radius);
        }
        long now = System.nanoTime();
        // From a new section or with new settings the search is done at once: something may show that did not before.
        // One that only follows terrain loading is spread over a few frames; at a far render distance it takes
        // several milliseconds, which were most of the slow frames in flight (2026-12-29).
        // So is one for a portal nobody looks at, such as the one the player has just come out of.
        // The search leaves the sections around the camera only by the space the camera is in (CameraSpace). Not through an
        // opening, where the lines come from elsewhere, and not for the world behind one.
        CameraSpace.Blocks blocks = cameraSpace && primary == this && occlusion && origin == position ? this::opaqueBlocks : null;
        int ex = net.minecraft.util.Mth.floor(origin.x), ey = net.minecraft.util.Mth.floor(origin.y), ez = net.minecraft.util.Mth.floor(origin.z);
        boolean elsewhere = (blocks != null) != spaceUsed || blocks != null && (nearChanged || !graph.space.holds(ex, ey, ez));
        if (nearChanged) {
            nearChanged = false;
            searchAhead.forget();
        }
        boolean anew = moved || elsewhere || radius != lastRadius || occlusion != lastOcclusion;
        boolean atOnce = frustum != null && (anew || unseenSearch);
        unseenSearch = frustum == null && (anew || unseenSearch);
        TerrainProfiler.begin(Stage.GRAPH);
        if (anew || atOnce || !searching && graphDirty && now - lastGraphSearch > GRAPH_REFRESH_NANOS) {
            cameraSectionX = sx;
            cameraSectionY = sy;
            cameraSectionZ = sz;
            lastRadius = radius;
            lastOcclusion = occlusion;
            graphDirty = false;
            lastGraphSearch = now;
            ObjectArrayList<RenderSection> ahead = atOnce ? searchAhead.take(origin, now, sx, sy, sz, radius, occlusion, reaching, this::nextStamp) : null;
            if (ahead != null) {
                reaching = reachable;
                searching = false;
                reached(ahead, groupsAhead, searchAhead.cells(), true);
                graph.space.copyFrom(searchAhead.space());
                spaceUsed = blocks != null;
                // Terrain may have changed since that search began: one from here follows, spread as usual.
                graphDirty = true;
                lastGraphSearch = now - GRAPH_REFRESH_NANOS;
            } else {
                spaceUsed = blocks != null;
                if (blocks == null) {
                    graph.space.clear();
                } else {
                    graph.space.fill(sx, sy, sz, ex, ey, ez, blocks);
                }
                graph.begin(sx, sy, sz, radius, level.getMinSection(), level.getSectionsCount(), occlusion, this::getOrCreate, reaching);
                searching = true;
                grouping = false;
                searchedFromNew = moved || atOnce;
            }
        }
        if (!atOnce && !anew) {
            searchAhead.step(origin, now, radius, level.getMinSection(), level.getSectionsCount(), occlusion, searchCells, this::getOrCreate, blocks, this::nextStamp);
        }
        int share = atOnce ? Integer.MAX_VALUE : Math.max(MIN_SEARCH_CELLS, searchCells / SEARCH_FRAMES);
        boolean sorted = false;
        if (searching && !grouping && graph.step(share)) {
            grouping = true;
            groups.begin(reaching, nextStamp());
            sorted = atOnce && groups.step(share);
        } else if (searching && grouping) {
            sorted = groups.step(share);
        }
        if (sorted) {
            searching = false;
            unseenSearch = false;
            ObjectArrayList<RenderSection> old = reachable;
            ObjectArrayList<RenderSection> result = reaching;
            reaching = old;
            reached(result, groups, graph.cells(), searchedFromNew);
        }
        TerrainProfiler.end(Stage.GRAPH);

        if (!unconfirmed.isEmpty() && !graphDirty && !searching && now - lastFirstBuild > SETTLED_NANOS && inFlight.get() == 0) {
            unconfirmed.clear(); // loading settled: what is there now stays
        }

        trimUnseen(now);
        if (frustum == null) {
            visible.clear();
            visibleRegions.clear();
            lastCullVersion = -1; // nothing of this frame's can be reused
            schedule(position);
            snapshots.sweep();
            return;
        }
        boolean reuse = canReuseVisibility(position, frustum);
        TerrainProfiler.begin(Stage.CULL);
        if (!reuse) {
            cull(position, frustum);
        }
        TerrainProfiler.end(Stage.CULL);
        TerrainProfiler.begin(Stage.SCHEDULE);
        schedule(position);
        snapshots.sweep();
        TerrainProfiler.end(Stage.SCHEDULE);
        TerrainProfiler.begin(Stage.RESORT);
        resortTranslucent(position);
        TerrainProfiler.end(Stage.RESORT);
        if (!reuse || stats.uploads > 0) {
            TerrainProfiler.begin(Stage.COMMANDS);
            buildCommands(position);
            TerrainProfiler.end(Stage.COMMANDS);
            TerrainProfiler.begin(Stage.SEND);
            gpu.finishCommands();
            TerrainProfiler.end(Stage.SEND);
            TerrainProfiler.count(stats.resorts, gpu.commandCount());
        }
    }

    /** Off: the sections around the camera are see-through, as before 2026-12-30 (self-test, to compare). */
    public static volatile boolean cameraSpace = true;
    private boolean spaceUsed;
    /** Opaque blocks right around the camera changed: a wall may be open now, and must not wait for the next search. */
    private boolean nearChanged;

    @Nullable
    private long[] opaqueBlocks(int x, int y, int z) {
        RenderSection section = sections.get(SectionPos.asLong(x, y, z));
        return section == null || !section.built ? null : section.opaque;
    }

    // ------------------------------------------------------------------ uploads

    /** How long loading took so far, for {@code debug/PackCompare}. */
    public String loadingReport() {
        return String.format(Locale.ROOT, "%d sections and %.1f MB in %d ms and %d frames; %.3f ms each, %d past the ring; waited %.1f ms a frame; handing out %.2f ms a frame, at most %.2f; frames while loading: median %.1f ms, slowest 5 %% %.1f, longest %.1f",
                loadedSections, loadedBytes / 1048576.0, (lastLoaded - created) / 1_000_000L, loadingFrames,
                loadingNanos / 1.0e6 / Math.max(1, loadedSections), com.NiceMan9018.AetherionCore.aetherion_core.gpu.buffer.DeviceArena.ringFull - ringFullAtStart,
                waitedNanos / 1.0e6 / Math.max(1, loadingFrames), handOutNanos / 1.0e6 / Math.max(1, handOuts), longestHandOut / 1.0e6, loadingFrame(0.5), loadingFrame(0.95), loadingFrame(1.0));
    }

    private double loadingFrame(double share) {
        long[] sorted = loadingFrameTimes.toLongArray();
        java.util.Arrays.sort(sorted);
        return sorted.length == 0 ? 0.0 : sorted[(int) Math.min(sorted.length - 1, sorted.length * share)] / 1.0e6;
    }

    private void uploadResults() {
        long start = System.nanoTime();
        int before = stats.uploads;
        long sinceLast = lastUploadStart == 0L ? 0L : start - lastUploadStart;
        frameNanos = lastUploadStart == 0L ? 0L : Math.min(start - lastUploadStart, LONGEST_FRAME_NANOS);
        lastUploadStart = start;
        if (queuedResults() == 0) {
            return;
        }
        gpu.awaitUploads();
        long ready = System.nanoTime();
        waitedNanos += ready - start;
        uploadSome(ready + Math.max(UPLOAD_BUDGET_NANOS, frameNanos / 8));
        if (stats.uploads > before) {
            lastLoaded = System.nanoTime();
            loadingNanos += lastLoaded - ready;
            loadedSections += stats.uploads - before;
            loadingFrames++;
            if (loadingFrameTimes.size() < 4096) {
                loadingFrameTimes.add(sinceLast);
            }
        }
    }

    private void uploadSome(long deadline) {
        while (true) {
            MeshResult result;
            synchronized (resultLock) {
                result = results.poll();
            }
            if (result == null) {
                return;
            }
            try {
                apply(result);
            } finally {
                result.free();
            }
            if (++stats.uploads % 4 == 0 && System.nanoTime() > deadline) {
                return;
            }
        }
    }

    private void apply(MeshResult result) {
        RenderSection section = result.section;
        if (section.removed || result.version != section.version) {
            return; // changed or unloaded while meshing; a newer build is (or will be) queued
        }
        freeMesh(section);
        boolean first = !section.built;
        if (first && dropUnreachable && !reached(section)) {
            // Cut off while it was meshing: only its visibility is needed. Dirty, so it is built if it is ever reached.
            finishBuild(section, result.visibility, result.opaque, result.blockEntities, result.globalBlockEntities);
            section.dirty = true;
            stats.droppedUnreachable++;
            return;
        }
        if (result.vertexCount > 0) {
            if (first) {
                unconfirmed.add(section);
                lastFirstBuild = System.nanoTime();
            }
            section.allocOffset = gpu.arena.allocate(result.vertexCount);
            section.allocCount = result.vertexCount;
            gpu.arena.upload(section.allocOffset, result.data, (long) result.vertexCount * gpu.stride);
            loadedBytes += (long) result.vertexCount * gpu.stride;
            gpu.indices.ensureCapacity(result.largestGroupQuads);
            System.arraycopy(result.groupStart, 0, section.groupStart, 0, section.groupStart.length);
            System.arraycopy(result.groupQuads, 0, section.groupQuads, 0, section.groupQuads.length);
            section.groupsChanged();
        }
        geometryVersion++;
        section.translucentData = result.translucentData;
        result.translucentData = 0L; // ownership moves to the section
        section.translucentQuads = result.translucentQuads;
        section.translucentCentroids = result.translucentCentroids;
        section.sortX = result.sortX;
        section.sortY = result.sortY;
        section.sortZ = result.sortZ;
        finishBuild(section, result.visibility, result.opaque, result.blockEntities, result.globalBlockEntities);
    }

    /**
     * Sections never built count as see-through, so while terrain loads the search runs through hills and
     * reaches caves that later turn out to be cut off. Their meshes used to stay for good (16-18 % of the
     * geometry, 2026-12-24). After a search from an unchanged camera section, those first built since
     * terrain last settled and not reached any more give their mesh back; they keep their visibility and
     * are built again if ever reached. Terrain that was there once loading settled is never dropped, nor
     * is anything when the camera moved on: that would show as holes when the player comes back.
     */
    private void dropCutOff(boolean moved) {
        if (unconfirmed.isEmpty()) {
            return;
        }
        if (moved || !dropUnreachable) {
            unconfirmed.clear();
            return;
        }
        int kept = 0;
        for (int i = 0, n = unconfirmed.size(); i < n; i++) {
            RenderSection section = unconfirmed.get(i);
            if (section.removed) {
                continue;
            }
            if (reached(section)) {
                unconfirmed.set(kept++, section);
            } else if (section.allocCount > 0) {
                freeMesh(section);
                section.dirty = true;
                stats.droppedUnreachable++;
            }
        }
        unconfirmed.size(kept);
    }

    private void finishBuild(RenderSection section, long visibility, @Nullable long[] opaque, List<BlockEntity> local, List<BlockEntity> global) {
        section.shownVersion = section.version;
        if (Math.abs(section.x - cameraSectionX) <= 1 && Math.abs(section.y - cameraSectionY) <= 1
                && Math.abs(section.z - cameraSectionZ) <= 1 && !Arrays.equals(section.opaque, opaque)) {
            nearChanged = true;
        }
        section.opaque = opaque;
        if (sightGrid != null) {
            sightGrid.put(section.x, section.y, section.z, section.opaque);
        }
        if (section.visibility != visibility || !section.built) {
            graphDirty = true;
        }
        section.visibility = visibility;
        section.blockEntities = local;
        if (!section.globalBlockEntities.isEmpty() || !global.isEmpty()) {
            levelRenderer.updateGlobalBlockEntities(section.globalBlockEntities, global);
        }
        section.globalBlockEntities = global;
        if (global.isEmpty()) {
            withGlobal.remove(section);
        } else {
            withGlobal.add(section);
        }
        section.built = true;
        section.region.relevantStale = true;
        geometryVersion++;
        stats.builtTotal++;
    }

    private void freeMesh(RenderSection section) {
        if (section.allocCount > 0) {
            gpu.arena.free(section.allocOffset, section.allocCount);
            geometryVersion++;
        }
        section.region.relevantStale = true;
        section.allocOffset = -1;
        section.allocCount = 0;
        Arrays.fill(section.groupQuads, 0);
        section.groupsChanged();
        if (section.translucentData != 0L) {
            MemoryUtil.nmemFree(section.translucentData);
            section.translucentData = 0L;
        }
        section.translucentQuads = 0;
        section.translucentCentroids = null;
        section.sortX = Double.NaN;
    }

    // ------------------------------------------------------------------ sections

    @Nullable
    private RenderSection getOrCreate(int x, int y, int z) {
        long key = SectionPos.asLong(x, y, z);
        RenderSection section = sections.get(key);
        if (section == null && level.getChunkSource().hasChunk(x, z)) {
            int rx = RenderRegion.regionX(x);
            int ry = RenderRegion.regionY(y);
            int rz = RenderRegion.regionZ(z);
            long regionKey = RenderRegion.key(rx, ry, rz);
            RenderRegion region = regions.get(regionKey);
            if (region == null) {
                region = new RenderRegion(rx, ry, rz);
                regions.put(regionKey, region);
            }
            region.sections++;
            section = new RenderSection(x, y, z, region);
            sections.put(key, section);
            scheduleWork = true;
        }
        return section;
    }

    private void remove(RenderSection section) {
        sections.remove(section.key);
        if (sightGrid != null) {
            sightGrid.remove(section.x, section.y, section.z);
        }
        section.unlink();
        section.removed = true;
        section.version++;
        freeMesh(section);
        if (!section.globalBlockEntities.isEmpty()) {
            levelRenderer.updateGlobalBlockEntities(section.globalBlockEntities, List.of());
            section.globalBlockEntities = List.of();
            withGlobal.remove(section);
        }
        section.blockEntities = List.of();
        RenderRegion region = section.region;
        if (--region.sections == 0) {
            regions.remove(RenderRegion.key(region.x, region.y, region.z));
        }
        graphDirty = true;
        geometryVersion++;
    }

    /** Drops sections that left the render distance (with one chunk of slack). */
    private void prune(int cameraX, int cameraZ, int radius) {
        ObjectArrayList<RenderSection> gone = null;
        for (RenderSection section : sections.values()) {
            if (!ChunkTrackingView.isInViewDistance(cameraX, cameraZ, radius + 1, section.x, section.z)) {
                if (gone == null) {
                    gone = new ObjectArrayList<>();
                }
                gone.add(section);
            }
        }
        if (gone != null) {
            for (RenderSection section : gone) {
                remove(section);
            }
        }
    }

    // ------------------------------------------------------------------ culling

    /**
     * Without a shader pack, sections wholly behind the fog are left out. A pack draws its own fog or none,
     * so with one only the render distance counts, as Iris does (B16: boss, Nether, water and blindness fog
     * hid terrain the pack shows).
     */
    private void setCullDistance(int radius) {
        if (extendedVertices() || NativePacks.drawsWorlds()) {
            distanceCull = AetherionConfig.fogCulling;
            cullEnd = radius * 16.0F;
            cullCylinder = true;
        } else {
            distanceCull = AetherionConfig.fogCulling && fog.start < fog.end && fog.opaque();
            cullEnd = fog.end;
            cullCylinder = fog.cylinder();
        }
    }

    private boolean canReuseVisibility(Vec3 camera, Frustum frustum) {
        org.joml.Matrix4f matrix = ((FrustumInvoker) frustum).aetherion$matrix();
        int flags = (distanceCull ? 1 : 0) | (AetherionConfig.faceCulling ? 2 : 0) | (cullCylinder ? 4 : 0);
        boolean same = lastCullVersion == geometryVersion && camera.x == lastCullX && camera.y == lastCullY
                && camera.z == lastCullZ && cullEnd == lastCullEnd && flags == lastFlags
                && matrix.equals(lastFrustum);
        if (!same) {
            lastCullVersion = geometryVersion;
            lastCullX = camera.x;
            lastCullY = camera.y;
            lastCullZ = camera.z;
            lastCullEnd = cullEnd;
            lastFlags = flags;
            lastFrustum.set(matrix);
        }
        return same;
    }

    /**
     * Fog and frustum tests, region first: a region wholly outside the frustum or wholly behind the fog
     * drops all its sections at once, and one wholly inside skips the per-section frustum test.
     */
    private void cull(Vec3 camera, Frustum frustum) {
        visible.clear();
        visibleRegions.clear();
        stats.known = sections.size();
        stats.reachable = reachable.size();
        stats.frustumCulled = 0;
        stats.fogCulled = 0;

        float fogEnd = cullEnd;
        boolean cylinder = cullCylinder;
        boolean fogCull = distanceCull;
        FrustumInvoker access = (FrustumInvoker) frustum;
        org.joml.FrustumIntersection planes = access.aetherion$intersection();
        double fx = access.aetherion$camX();
        double fy = access.aetherion$camY();
        double fz = access.aetherion$camZ();

        for (int r = 0, regionCount = reachableRegions.size(); r < regionCount; r++) {
            RenderRegion region = reachableRegions.get(r);
            ObjectArrayList<RenderSection> list = region.relevant();
            if (list.isEmpty()) {
                continue;
            }
            int minX = region.originX(), minY = region.originY(), minZ = region.originZ();
            int maxX = minX + 128, maxY = minY + 64, maxZ = minZ + 128;

            int fog = 0; // 0: all in front of the fog end, 1: straddles it, 2: all behind it
            if (fogCull) {
                if (beyond(camera, minX, minY, minZ, maxX, maxY, maxZ, fogEnd, cylinder, false)) {
                    stats.fogCulled += list.size();
                    continue;
                }
                fog = beyond(camera, minX, minY, minZ, maxX, maxY, maxZ, fogEnd, cylinder, true) ? 1 : 0;
            }
            boolean containsCamera = camera.x > minX - 32 && camera.x < maxX + 32 && camera.y > minY - 32
                    && camera.y < maxY + 32 && camera.z > minZ - 32 && camera.z < maxZ + 32;
            int frustumClass = containsCamera ? org.joml.FrustumIntersection.INTERSECT
                    : planes.intersectAab((float) (minX - 1 - fx), (float) (minY - 1 - fy), (float) (minZ - 1 - fz),
                            (float) (maxX + 1 - fx), (float) (maxY + 1 - fy), (float) (maxZ + 1 - fz));
            if (frustumClass >= 0) {
                stats.frustumCulled += list.size();
                continue;
            }
            boolean allInside = frustumClass == org.joml.FrustumIntersection.INSIDE;
            region.visibleFrom = visible.size();
            region.whole = allInside && fog == 0;
            if (region.whole) {
                visible.addAll(list); // one array copy
                region.visibleTo = visible.size();
                visibleRegions.add(region);
                continue;
            }
            for (int i = 0, n = list.size(); i < n; i++) {
                RenderSection section = list.get(i);
                int sx = section.originX(), sy = section.originY(), sz = section.originZ();
                if (fog == 1 && beyond(camera, sx, sy, sz, sx + 16, sy + 16, sz + 16, fogEnd, cylinder, false)) {
                    stats.fogCulled++;
                    continue;
                }
                if (!allInside) {
                    boolean near = Math.abs(section.x - cameraSectionX) <= 1 && Math.abs(section.y - cameraSectionY) <= 1
                            && Math.abs(section.z - cameraSectionZ) <= 1;
                    if (!near && !planes.testAab((float) (sx - 1 - fx), (float) (sy - 1 - fy), (float) (sz - 1 - fz),
                            (float) (sx + 17 - fx), (float) (sy + 17 - fy), (float) (sz + 17 - fz))) {
                        stats.frustumCulled++;
                        continue;
                    }
                }
                visible.add(section);
            }
            region.visibleTo = visible.size();
            if (region.visibleTo > region.visibleFrom) {
                visibleRegions.add(region);
            }
        }
        stats.visible = visible.size();
        stats.occlusionCulled = lastOcclusion ? Math.max(0, stats.known - stats.reachable) : 0;
    }

    /**
     * Fog distance test of a box against {@code fogEnd}, measured like vanilla's fog shader (sphere, or
     * cylinder = max of horizontal and vertical distance). {@code farthest} tests the box's farthest
     * point instead of its nearest, i.e. "does any part reach past the fog end".
     */
    private static boolean beyond(Vec3 camera, int minX, int minY, int minZ, int maxX, int maxY, int maxZ,
                                  float fogEnd, boolean cylinder, boolean farthest) {
        double dx, dy, dz;
        if (farthest) {
            dx = Math.max(Math.abs(minX - camera.x), Math.abs(maxX - camera.x));
            dy = Math.max(Math.abs(minY - camera.y), Math.abs(maxY - camera.y));
            dz = Math.max(Math.abs(minZ - camera.z), Math.abs(maxZ - camera.z));
        } else {
            dx = Math.max(0.0, Math.max(minX - camera.x, camera.x - maxX));
            dy = Math.max(0.0, Math.max(minY - camera.y, camera.y - maxY));
            dz = Math.max(0.0, Math.max(minZ - camera.z, camera.z - maxZ));
        }
        double end = fogEnd;
        double horizontalSq = dx * dx + dz * dz;
        return cylinder ? horizontalSq > end * end || dy > end : horizontalSq + dy * dy > end * end;
    }

    // ------------------------------------------------------------------ meshing

    private void schedule(Vec3 camera) {
        if (cornersDue != 0L && System.nanoTime() >= cornersDue) {
            cornersDue = 0L;
            scheduleWork = true;
            if (cornersMissing.size() > 4096) {
                cornersMissing.clear(); // mostly chunks left behind long ago
            }
        }
        if (!scheduleWork) {
            return;
        }
        int perThread = (int) Math.max(SECTIONS_PER_THREAD, SECTIONS_PER_THREAD * frameNanos / USUAL_FRAME_NANOS);
        int capacity = workers.threadCount() * perThread - inFlight.get();
        if (queuedResults() > workers.threadCount() * QUEUED_PER_THREAD) {
            capacity = Math.min(capacity, workers.threadCount()); // the graphics card is behind; leave room for urgent ones
        }
        if (capacity <= 0) {
            return;
        }
        settledColumns.clear();
        long start = System.nanoTime();
        // Urgent changes (a block the player just placed or broke) first, then visible, then the rest.
        for (int pass = 0; pass < 3 && capacity > 0; pass++) {
            ObjectArrayList<RenderSection> list = pass == 2 ? reachable : visible;
            for (int i = 0, n = list.size(); i < n && capacity > 0; i++) {
                RenderSection section = list.get(i);
                if (!section.dirty || section.removed || pass == 0 && !section.important || pass == 2 && !wanted(section) || !canBuild(section, camera)) {
                    continue;
                }
                if (submit(section, camera)) {
                    capacity = System.nanoTime() - start > HAND_OUT_NANOS ? 0 : capacity - 1;
                }
            }
        }
        long took = System.nanoTime() - start;
        handOutNanos += took;
        longestHandOut = Math.max(longestHandOut, took);
        handOuts++;
        if (capacity > 0) {
            scheduleWork = false; // everything buildable is queued; wait for a change before scanning again
        }
    }

    private boolean canBuild(RenderSection section, Vec3 camera) {
        ClientChunkCache chunks = level.getChunkSource();
        if (!chunks.hasChunk(section.x, section.z)
                || !level.getLightEngine().lightOnInSection(SectionPos.of(section.x, section.y, section.z))) {
            return false;
        }
        double dx = section.originX() + 8 - camera.x;
        double dy = section.originY() + 8 - camera.y;
        double dz = section.originZ() + 8 - camera.z;
        if (dx * dx + dy * dy + dz * dz <= NEIGHBOURS_REQUIRED_BEYOND_SQ) {
            return true; // like vanilla: build nearby sections right away, even at the edge of loaded chunks
        }
        return surrounded(section.x, section.z);
    }

    /**
     * All eight chunks around it are there with their light, as Sodium asks too. With only the four beside
     * it, a section was built again for every corner and every light update that came later (four times on
     * average while flying, 2026-12-26), and blended its biome colours with chunks that were not there.
     * At the edge of what the server sends some corners never come: after {@link #CORNERS_WAIT_NANOS} the
     * four are enough.
     */
    private boolean surrounded(int x, int z) {
        long key = ChunkPos.asLong(x, z);
        byte known = settledColumns.getOrDefault(key, (byte) -1);
        if (known < 0) {
            boolean beside = lit(x - 1, z) && lit(x + 1, z) && lit(x, z - 1) && lit(x, z + 1);
            boolean corners = beside && lit(x - 1, z - 1) && lit(x + 1, z - 1) && lit(x - 1, z + 1) && lit(x + 1, z + 1);
            if (beside && !corners) {
                long now = System.nanoTime();
                long since = cornersMissing.putIfAbsent(key, now);
                if (since == cornersMissing.defaultReturnValue()) {
                    since = now;
                }
                corners = now - since >= CORNERS_WAIT_NANOS;
                if (!corners && (cornersDue == 0L || since + CORNERS_WAIT_NANOS < cornersDue)) {
                    cornersDue = since + CORNERS_WAIT_NANOS;
                }
            } else {
                cornersMissing.remove(key);
            }
            known = (byte) (corners ? 1 : 0);
            settledColumns.put(key, known);
        }
        return known == 1;
    }

    private boolean lit(int x, int z) {
        return level.getChunkSource().hasChunk(x, z) && level.getLightEngine().lightOnInSection(SectionPos.of(x, 0, z));
    }

    /** Returns true when a worker task was queued (empty sections finish immediately). */
    private boolean submit(RenderSection section, Vec3 camera) {
        boolean urgent = section.important;
        section.dirty = false;
        section.important = false;
        section.urgentResult = urgent;
        LevelChunk chunk = level.getChunk(section.x, section.z);
        List<AddSectionGeometryEvent.AdditionalSectionRenderer> extra =
                ClientHooks.gatherAdditionalRenderers(new BlockPos(section.originX(), section.originY(), section.originZ()), level);
        if (chunk.getSection(level.getSectionIndexFromSectionY(section.y)).hasOnlyAir() && extra.isEmpty()) {
            freeMesh(section);
            finishBuild(section, RenderSection.ALL_VISIBLE, null, List.of(), List.of());
            return false;
        }
        RenderChunkRegion region = snapshots.region(level, section.x, section.y, section.z);
        inFlight.incrementAndGet();
        workers.submit(new BuildTask(this, section, section.version, region, extra, camera.x, camera.y, camera.z), urgent);
        return true;
    }

    @Override
    public boolean isClosed() {
        return closed;
    }

    @Override
    public void accept(MeshResult result) {
        synchronized (resultLock) {
            if (closed) {
                result.free();
            } else if (result.section.urgentResult) {
                results.addFirst(result);
            } else {
                results.add(result);
            }
        }
    }

    @Override
    public it.unimi.dsi.fastutil.longs.LongSet hiddenBlocks() {
        return com.NiceMan9018.AetherionCore.aetherion_core.chunk.compile.HiddenBlocks.in(level.dimension());
    }

    @Override
    public boolean extendedVertices() {
        return gpu.extended;
    }

    @Override
    public void taskFinished() {
        inFlight.decrementAndGet();
    }

    // ------------------------------------------------------------------ translucency

    private void resortTranslucent(Vec3 camera) {
        int budget = MAX_RESORTS_PER_FRAME;
        for (int i = 0, n = visible.size(); i < n && budget > 0; i++) {
            RenderSection section = visible.get(i);
            if (section.translucentQuads == 0 || sortHolds(section, camera)) {
                continue;
            }
            resort(section, camera);
            budget--;
        }
    }

    /**
     * Whether its quads are still in order. The farther away a section is, the less a step changes which of its
     * quads is nearer: one block counts within 16 blocks, two at 32, and so on, for the same error everywhere.
     * Sorting all of them after every block was the most expensive terrain step in flight (2026-12-28).
     */
    private static boolean sortHolds(RenderSection section, Vec3 camera) {
        double dx = camera.x - section.sortX;
        double dy = camera.y - section.sortY;
        double dz = camera.z - section.sortZ;
        double moved = dx * dx + dy * dy + dz * dz;
        double cx = camera.x - (section.originX() + 8);
        double cy = camera.y - (section.originY() + 8);
        double cz = camera.z - (section.originZ() + 8);
        return moved <= Math.max(1.0, (cx * cx + cy * cy + cz * cz) / 256.0); // false for NaN: never sorted yet
    }

    private void resort(RenderSection section, Vec3 camera) {
        int quads = section.translucentQuads;
        int quadBytes = gpu.stride * 4;
        long bytes = (long) quads * quadBytes;
        if (bytes > sortScratchBytes) {
            sortScratch = MemoryUtil.nmemRealloc(sortScratch, bytes);
            sortScratchBytes = bytes;
        }
        if (sortKeys.length < quads) {
            sortKeys = new long[Math.max(quads, sortKeys.length * 2)];
        }
        RenderRegion region = section.region;
        TranslucentOrder.sort(section.translucentData, section.translucentCentroids, quads, sortScratch,
                (float) (camera.x - region.originX()), (float) (camera.y - region.originY()),
                (float) (camera.z - region.originZ()), sortKeys, quadBytes);
        int slot = TerrainLayer.TRANSLUCENT.ordinal() * FaceGroups.COUNT + FaceGroups.UNASSIGNED;
        gpu.arena.upload(section.allocOffset + section.groupStart[slot], sortScratch, bytes);
        section.sortX = camera.x;
        section.sortY = camera.y;
        section.sortZ = camera.z;
        stats.resorts++;
    }

    /**
     * Phase 7.5 check of what is drawn (render thread; reads the GPU arena back, so only for tests).
     * <ul>
     *   <li>{@code quadErrors}: sections whose translucent quads, as stored on the GPU, are not back to
     *       front from the point they were last sorted for (quad centres decoded from the vertices).</li>
     *   <li>{@code orderErrors}: pairs of translucent sections drawn in an order where the first one lies
     *       between the camera's section and the second on every axis (so it can hide it and must be
     *       drawn after it).</li>
     *   <li>{@code stale}: translucent sections last sorted too far from {@code camera} ({@link #sortHolds});
     *       {@code staleMax} the largest such distance.</li>
     * </ul>
     */
    public record TranslucentAudit(int sections, long quads, int quadErrors, int orderErrors, int stale, double staleMax) {
    }

    public TranslucentAudit auditTranslucency(Vec3 camera) {
        int stride = gpu.stride;
        int slot = TerrainLayer.TRANSLUCENT.ordinal() * FaceGroups.COUNT + FaceGroups.UNASSIGNED;
        // The sections in the order the translucent layer's commands draw them, as drawLayer walks them:
        // each command's base vertex is where its section's translucent quads start in the arena.
        it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap<RenderSection> byStart = new it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap<>();
        for (RenderSection section : visible) {
            if (section.hasGeometry() && section.groupQuads[slot] > 0) {
                byStart.put(section.allocOffset + section.groupStart[slot], section);
            }
        }
        ObjectArrayList<RenderSection> drawOrder = new ObjectArrayList<>();
        int l = TerrainLayer.TRANSLUCENT.ordinal();
        for (int r = 0, n = drawRegions.size(); r < n; r++) {
            RenderRegion region = drawRegions.get(farFirst(TerrainLayer.TRANSLUCENT) ? n - 1 - r : r);
            for (int c = 0; c < region.commandCount[l]; c++) {
                RenderSection section = byStart.get(gpu.mainCommandBaseVertex(region.firstCommand[l] + c));
                if (section != null) {
                    drawOrder.add(section);
                }
            }
        }
        int quadErrors = 0;
        int stale = 0;
        double staleMax = 0.0;
        long totalQuads = 0;
        int previous = GL15C.glGetInteger(GL31C.GL_COPY_READ_BUFFER) /* = the binding query */;
        GL15C.glBindBuffer(GL31C.GL_COPY_READ_BUFFER, gpu.arena.buffer());
        try {
            for (RenderSection section : drawOrder) {
                int quads = section.groupQuads[slot];
                totalQuads += quads;
                java.nio.ByteBuffer data = MemoryUtil.memAlloc(quads * stride * 4);
                try {
                    GL15C.glGetBufferSubData(GL31C.GL_COPY_READ_BUFFER,
                            (long) (section.allocOffset + section.groupStart[slot]) * stride, data);
                    float sx = (float) (section.sortX - section.region.originX());
                    float sy = (float) (section.sortY - section.region.originY());
                    float sz = (float) (section.sortZ - section.region.originZ());
                    double last = Double.MAX_VALUE;
                    for (int q = 0; q < quads; q++) {
                        float cx = 0, cy = 0, cz = 0;
                        for (int v = 0; v < 4; v++) {
                            int at = (q * 4 + v) * stride;
                            cx += TerrainFormat.decodePosition(Short.toUnsignedInt(data.getShort(at)));
                            cy += TerrainFormat.decodePosition(Short.toUnsignedInt(data.getShort(at + 2)));
                            cz += TerrainFormat.decodePosition(Short.toUnsignedInt(data.getShort(at + 4)));
                        }
                        double dx = cx / 4.0 - sx, dy = cy / 4.0 - sy, dz = cz / 4.0 - sz;
                        double distance = Math.sqrt(dx * dx + dy * dy + dz * dz);
                        if (distance > last + 0.02) { // positions are stored at 1/256 block
                            quadErrors++;
                            break;
                        }
                        last = distance;
                    }
                } finally {
                    MemoryUtil.memFree(data);
                }
                double moved = Math.sqrt(Math.pow(camera.x - section.sortX, 2) + Math.pow(camera.y - section.sortY, 2)
                        + Math.pow(camera.z - section.sortZ, 2));
                if (!sortHolds(section, camera)) {
                    stale++;
                    staleMax = Math.max(staleMax, Double.isNaN(moved) ? Double.POSITIVE_INFINITY : moved);
                }
            }
        } finally {
            GL15C.glBindBuffer(GL31C.GL_COPY_READ_BUFFER, previous);
        }
        int cx = SectionPos.posToSectionCoord(camera.x);
        int cy = SectionPos.posToSectionCoord(camera.y);
        int cz = SectionPos.posToSectionCoord(camera.z);
        int orderErrors = 0;
        for (int i = 0; i < drawOrder.size(); i++) {
            RenderSection first = drawOrder.get(i);
            for (int j = i + 1; j < drawOrder.size(); j++) {
                if (between(first, drawOrder.get(j), cx, cy, cz)) {
                    orderErrors++;
                }
            }
        }
        return new TranslucentAudit(drawOrder.size(), totalQuads, quadErrors, orderErrors, stale, staleMax);
    }

    /** Self-test negative control (7.5): translucent sections drawn nearest first, so the audit must report pairs. */
    public static volatile boolean nearFirstForTest;

    /** Sorted layers draw regions and sections farthest first. */
    private static boolean farFirst(TerrainLayer layer) {
        return layer.sorted && !nearFirstForTest;
    }

    /** Tests: every translucent section is sorted again and the draw commands rebuilt, over the next frames. */
    public void resortAllForTest() {
        for (RenderSection section : visible) {
            section.sortX = Double.NaN;
        }
        lastCullVersion = -1;
    }

    /** {@code near} lies between the camera's section and {@code far} on every axis, closer on at least one. */
    private static boolean between(RenderSection near, RenderSection far, int cx, int cy, int cz) {
        return axisBetween(near.x - cx, far.x - cx) && axisBetween(near.y - cy, far.y - cy) && axisBetween(near.z - cz, far.z - cz)
                && Math.abs(near.x - cx) + Math.abs(near.y - cy) + Math.abs(near.z - cz)
                < Math.abs(far.x - cx) + Math.abs(far.y - cy) + Math.abs(far.z - cz);
    }

    private static boolean axisBetween(int near, int far) {
        return near == 0 || far != 0 && (near > 0) == (far > 0) && Math.abs(near) <= Math.abs(far);
    }

    private long nextStamp() {
        return ++lastStamp;
    }

    /** An occlusion search is complete and sorted by region. */
    private void reached(ObjectArrayList<RenderSection> result, RegionGroups groups, int cells, boolean fromNewSection) {
        reachable = result;
        searchCells = cells;
        searchStamp = groups.apply(reachableRegions);
        dropCutOff(fromNewSection);
        stats.graphSearches++;
        geometryVersion++;
        scheduleWork = true;
    }

    // ------------------------------------------------------------------ draw commands

    private void buildCommands(Vec3 camera) {
        drawRegions.clear();
        gpu.resetCommands();
        long skipped = 0;
        long drawn = 0;
        boolean faceCulling = AetherionConfig.faceCulling;
        long keyX = FaceGroups.maskKey(camera.x);
        long keyY = FaceGroups.maskKey(camera.y);
        long keyZ = FaceGroups.maskKey(camera.z);
        for (int r = 0, regionCount = visibleRegions.size(); r < regionCount; r++) {
            RenderRegion region = visibleRegions.get(r);
            if (!region.keepsCommands(keyX, keyY, keyZ, faceCulling)) {
                for (int i = region.visibleFrom; i < region.visibleTo; i++) {
                    RenderSection section = visible.get(i);
                    if (!section.hasGeometry()) {
                        continue;
                    }
                    int mask = faceCulling
                            ? FaceGroups.visibleMask(camera.x, camera.y, camera.z, section.originX(), section.originY(), section.originZ())
                            : FaceGroups.ALL;
                    int[] draws = section.draws;
                    int runLayer = -1;
                    int runStart = 0;
                    int runQuads = 0;
                    for (int d = 0; d < draws.length; d += 3) {
                        int layer = draws[d] / FaceGroups.COUNT;
                        int count = draws[d + 2];
                        if ((mask & 1 << draws[d] % FaceGroups.COUNT) == 0 && !TerrainLayer.VALUES[layer].sorted) {
                            region.quadsSkipped += count;
                            continue;
                        }
                        int start = draws[d + 1];
                        if (layer == runLayer && runStart + runQuads * 4 == start) {
                            runQuads += count; // contiguous with the previous group: same command
                        } else {
                            if (runQuads > 0) {
                                region.addCommand(runLayer, runQuads, runStart);
                            }
                            runLayer = layer;
                            runStart = start;
                            runQuads = count;
                        }
                        region.quadsDrawn += count;
                    }
                    if (runQuads > 0) {
                        region.addCommand(runLayer, runQuads, runStart);
                    }
                }
            }
            drawn += region.quadsDrawn;
            skipped += region.quadsSkipped;
            if (region.hasCommands()) {
                drawRegions.add(region);
            }
        }

        for (TerrainLayer layer : TerrainLayer.VALUES) {
            int l = layer.ordinal();
            for (int r = 0, n = drawRegions.size(); r < n; r++) {
                RenderRegion region = drawRegions.get(farFirst(layer) ? n - 1 - r : r);
                int[] commands = region.commands[l];
                int count = region.commandCount[l];
                region.firstCommand[l] = gpu.commandCount();
                for (int c = 0; c < count; c++) {
                    int index = farFirst(layer) ? count - 1 - c : c; // translucent: far sections first
                    gpu.addCommand(commands[index * 2], commands[index * 2 + 1]);
                }
            }
        }
        stats.commands = gpu.commandCount();
        stats.quadsDrawn = drawn;
        stats.quadsSkippedByFaceCulling = skipped;
    }

    /** Draws one vanilla chunk layer of the player's world; the caller has set up the RenderType's state. */
    public void drawLayer(RenderType type, double cameraX, double cameraY, double cameraZ, Matrix4f modelView, Matrix4f projection) {
        TerrainLayer layer = TerrainLayer.of(type);
        if (layer != null) {
            float[] clip = com.NiceMan9018.AetherionCore.aetherion_core.portal.PortalRenderer.viewerClip();
            if (clip != null) {
                com.NiceMan9018.AetherionCore.aetherion_core.portal.GlClip.enable();
            }
            drawLayer(layer, cameraX, cameraY, cameraZ, modelView, projection, vanillaFog.captureVanilla(), 0, clip);
            if (clip != null) {
                com.NiceMan9018.AetherionCore.aetherion_core.portal.GlClip.disable();
            }
        }
    }

    /**
     * Draws one layer with explicit fog, lightmap and clip plane (see {@link TerrainGpu#beginLayer}).
     * The caller has set up the layer's RenderType state.
     */
    public void drawLayer(TerrainLayer layer, double cameraX, double cameraY, double cameraZ, Matrix4f modelView,
                          Matrix4f projection, FogParams drawFog, int lightmap, @Nullable float[] clipPlane) {
        int l = layer.ordinal();
        boolean any = false;
        for (int r = 0, n = drawRegions.size(); r < n && !any; r++) {
            any = drawRegions.get(r).commandCount[l] > 0;
        }
        if (!any) {
            return;
        }
        gpu.beginLayer(layer, modelView, projection, drawFog, lightmap, clipPlane);
        for (int r = 0, n = drawRegions.size(); r < n; r++) {
            RenderRegion region = drawRegions.get(farFirst(layer) ? n - 1 - r : r);
            int count = region.commandCount[l];
            if (count == 0) {
                continue;
            }
            gpu.drawRegion((float) (region.originX() - cameraX), (float) (region.originY() - cameraY),
                    (float) (region.originZ() - cameraZ), region.firstCommand[l], count);
            stats.regionDraws++;
            stats.commandsDrawn += count;
        }
        gpu.endLayer();
        if (CHECK_GL_ERRORS) {
            int error;
            while ((error = GL11C.glGetError()) != GL11C.GL_NO_ERROR) {
                if (glErrors++ < 5) {
                    LOGGER.error("GL error 0x{} after drawing {}", Integer.toHexString(error), layer);
                }
            }
        }
    }

    // ================================================================== shadow pass (Phase 4b.5d)

    /**
     * Prepares the shadow pass's draw commands: of the sections the last occlusion search reached (in any
     * direction from the camera), those with geometry inside the shadow camera's view whose shadow
     * may fall inside the camera's view, all face groups (the light, not the camera, decides which faces
     * matter). Call between {@link #beginFrame} and the first layer; then {@link #drawShadowLayer} per layer.
     *
     * @param shadowViewProjection shadow projection × shadow model view, for camera-relative positions
     * @param viewModelView        the camera's rotation, or null to keep sections whatever the view (9.2)
     * @param viewProjection       the camera's projection, or null
     * @return the number of commands
     */
    public int prepareShadow(Vec3 camera, Matrix4f shadowViewProjection, Matrix4f shadowModelView,
                             @Nullable Matrix4f viewModelView, @Nullable Matrix4f viewProjection,
                             float maxDistance, float safeDistance) {
        shadowViewCull.setDistances(maxDistance, safeDistance, SHADOW_SLACK / 2);
        shadowViewCull.set(viewModelView, viewProjection, shadowModelView,
                ShadowViewCull.TURN_DEGREES, SHADOW_SLACK / 2, SHADOW_TURN);
        Vec3 built = shadowBuiltCamera[0];
        boolean rebuild = shadowBuiltVersion != geometryVersion || shadowViewCull.stale()
                || Math.abs(camera.x - built.x) >= SHADOW_SLACK / 2 || Math.abs(camera.y - built.y) >= SHADOW_SLACK / 2
                || Math.abs(camera.z - built.z) >= SHADOW_SLACK / 2 || !sameRotation(shadowModelView, shadowBuiltView, SHADOW_TURN);
        if (rebuild) {
            shadowBuiltVersion = geometryVersion;
            shadowBuiltCamera[0] = camera;
            shadowBuiltView.set(shadowModelView);
            shadowRebuilds++;
            shadowViewCull.markBuilt();
            // The map's sides only: depth is the pack's to squash, so casters past the near plane still count.
            Matrix4f sides = new Matrix4f(shadowViewProjection).m02(0.0F).m12(0.0F).m22(0.0F).m32(0.0F);
            collectShadowCandidates(camera, new org.joml.FrustumIntersection(sides, false));
        }
        boolean forView = viewModelView != null && viewProjection != null;
        if (!rebuild && forView == shadowPickedForView && camera.equals(shadowPickedCamera[0])
                && sameRotation(shadowModelView, shadowPickedLight, SHADOW_PICK_TURN)
                && (!forView || viewModelView.equals(shadowPickedView) && viewProjection.equals(shadowPickedProjection))) {
            return shadowBuiltCommands;
        }
        shadowPickedForView = forView;
        shadowPickedCamera[0] = camera;
        shadowPickedLight.set(shadowModelView);
        if (forView) {
            shadowPickedView.set(viewModelView);
            shadowPickedProjection.set(viewProjection);
        }
        shadowPickCull.setDistances(maxDistance, safeDistance, 0.0F);
        shadowPickCull.set(viewModelView, viewProjection, shadowModelView, 0.0F, 0.0F, SHADOW_PICK_TURN);
        selectShadow(camera);
        return shadowBuiltCommands;
    }

    /** The sections the shadow pass may need until the next rebuild, with a margin for the camera's and the sun's moves. */
    private void collectShadowCandidates(Vec3 camera, org.joml.FrustumIntersection planes) {
        shadowWideCulled = 0;
        shadowCandidateRegions.clear();
        shadowCandidateFirst.clear();
        shadowCandidateCorners.clear();
        shadowCandidateRanges.clear();
        shadowQuads.clear();
        shadowStarts.clear();
        for (int r = 0, regionCount = reachableRegions.size(); r < regionCount; r++) {
            RenderRegion region = reachableRegions.get(r);
            float minX = (float) (region.originX() - camera.x);
            float minY = (float) (region.originY() - camera.y);
            float minZ = (float) (region.originZ() - camera.z);
            float e = SHADOW_SLACK;
            if (!planes.testAab(minX - e, minY - e, minZ - e, minX + 128 + e, minY + 64 + e, minZ + 128 + e)
                    || !shadowViewCull.withinDistance(minX, minY, minZ, minX + 128, minY + 64, minZ + 128)) {
                continue;
            }
            boolean regionInView = shadowViewCull.mayShadowView(minX - 1, minY - 1, minZ - 1, minX + 129, minY + 65, minZ + 129);
            int firstSection = shadowCandidateCorners.size() / 3;
            ObjectArrayList<RenderSection> list = region.reachable;
            for (int i = 0, n = list.size(); i < n; i++) {
                RenderSection section = list.get(i);
                if (section.removed || !section.hasGeometry()) {
                    continue;
                }
                float sx = (float) (section.originX() - camera.x);
                float sy = (float) (section.originY() - camera.y);
                float sz = (float) (section.originZ() - camera.z);
                if (!planes.testAab(sx - e, sy - e, sz - e, sx + 16 + e, sy + 16 + e, sz + 16 + e)
                        || !shadowViewCull.withinDistance(sx, sy, sz, sx + 16, sy + 16, sz + 16)) {
                    continue;
                }
                // Model faces may reach one block outside their section (FaceGroups' overhang).
                if (!regionInView || !shadowViewCull.mayShadowView(sx - 1, sy - 1, sz - 1, sx + 17, sy + 17, sz + 17)) {
                    shadowWideCulled++;
                    continue;
                }
                shadowCandidateCorners.add(section.originX());
                shadowCandidateCorners.add(section.originY());
                shadowCandidateCorners.add(section.originZ());
                for (int l = 0; l < TerrainLayer.COUNT; l++) {
                    shadowCandidateRanges.add(shadowQuads.size());
                    if ((section.layerMask & 1 << l) != 0) {
                        addShadowRanges(section, l);
                    }
                }
            }
            if (shadowCandidateCorners.size() / 3 > firstSection) {
                shadowCandidateRegions.add(region);
                shadowCandidateFirst.add(firstSection);
            }
        }
        shadowCandidateFirst.add(shadowCandidateCorners.size() / 3);
        shadowCandidateRanges.add(shadowQuads.size());

        // Block entities may stand in sections without geometry, so this looks at every reachable section.
        shadowBlockEntityCandidates.clear();
        for (int i = 0, n = reachable.size(); i < n; i++) {
            RenderSection section = reachable.get(i);
            if (section.removed || section.blockEntities.isEmpty()) {
                continue;
            }
            float x = (float) (section.originX() - camera.x);
            float y = (float) (section.originY() - camera.y);
            float z = (float) (section.originZ() - camera.z);
            float e = SHADOW_SLACK;
            if (planes.testAab(x - e, y - e, z - e, x + 16 + e, y + 16 + e, z + 16 + e)
                    && reachesShadow(shadowViewCull, camera, section.originX(), section.originY(), section.originZ())) {
                shadowBlockEntityCandidates.add(section);
            }
        }
    }

    /** A layer's quads in a section, as runs that follow each other in the vertex buffer (usually one). */
    private void addShadowRanges(RenderSection section, int layer) {
        int base = layer * FaceGroups.COUNT;
        int first = -1;
        int quads = 0;
        for (int group = 0; group < FaceGroups.COUNT; group++) {
            int count = section.groupQuads[base + group];
            if (count == 0) {
                continue;
            }
            int start = section.allocOffset + section.groupStart[base + group];
            if (quads > 0 && first + quads * 4 == start) {
                quads += count;
            } else {
                if (quads > 0) {
                    shadowQuads.add(quads);
                    shadowStarts.add(first);
                }
                first = start;
                quads = count;
            }
        }
        if (quads > 0) {
            shadowQuads.add(quads);
            shadowStarts.add(first);
        }
    }

    /** Picks this frame's sections from the candidates and writes their commands. */
    private void selectShadow(Vec3 camera) {
        shadowViewCulled = shadowWideCulled;
        shadowSections = 0;
        shadowRegions.clear();
        gpu.selectCommands(true);
        try {
            gpu.resetCommands();
            for (int r = 0, n = shadowCandidateRegions.size(); r < n; r++) {
                shadowPicked.clear();
                for (int i = shadowCandidateFirst.getInt(r), end = shadowCandidateFirst.getInt(r + 1); i < end; i++) {
                    if (reachesShadow(shadowPickCull, camera, shadowCandidateCorners.getInt(i * 3),
                            shadowCandidateCorners.getInt(i * 3 + 1), shadowCandidateCorners.getInt(i * 3 + 2))) {
                        shadowPicked.add(i);
                    } else {
                        shadowViewCulled++;
                    }
                }
                if (shadowPicked.isEmpty()) {
                    continue;
                }
                shadowSections += shadowPicked.size();
                int index = shadowRegions.size();
                if ((index + 1) * TerrainLayer.COUNT > shadowFirst.length) {
                    shadowFirst = Arrays.copyOf(shadowFirst, shadowFirst.length * 2);
                    shadowCount = Arrays.copyOf(shadowCount, shadowCount.length * 2);
                }
                for (int l = 0; l < TerrainLayer.COUNT; l++) {
                    int first = gpu.commandCount();
                    for (int k = 0, picked = shadowPicked.size(); k < picked; k++) {
                        int slot = shadowPicked.getInt(k) * TerrainLayer.COUNT + l;
                        for (int c = shadowCandidateRanges.getInt(slot), end = shadowCandidateRanges.getInt(slot + 1); c < end; c++) {
                            gpu.addCommand(shadowQuads.getInt(c), shadowStarts.getInt(c));
                        }
                    }
                    shadowFirst[index * TerrainLayer.COUNT + l] = first;
                    shadowCount[index * TerrainLayer.COUNT + l] = gpu.commandCount() - first;
                }
                shadowRegions.add(shadowCandidateRegions.get(r));
            }
            gpu.finishCommands();
            shadowBuiltCommands = gpu.commandCount();
        } finally {
            gpu.selectCommands(false);
        }
        shadowBlockEntitySections.clear();
        for (int i = 0, n = shadowBlockEntityCandidates.size(); i < n; i++) {
            RenderSection section = shadowBlockEntityCandidates.get(i);
            if (reachesShadow(shadowPickCull, camera, section.originX(), section.originY(), section.originZ())) {
                shadowBlockEntitySections.add(section);
            }
        }
    }

    /** Whether the section at this corner is within the pass's distance and may cast a shadow into the view. */
    private static boolean reachesShadow(ShadowViewCull cull, Vec3 camera, int cornerX, int cornerY, int cornerZ) {
        float x = (float) (cornerX - camera.x);
        float y = (float) (cornerY - camera.y);
        float z = (float) (cornerZ - camera.z);
        return cull.withinDistance(x, y, z, x + 16, y + 16, z + 16)
                && cull.mayShadowView(x - 1, y - 1, z - 1, x + 17, y + 17, z + 17);
    }

    /**
     * Whether the shadow of a box (relative to the camera) may fall inside the view the last
     * {@link #prepareShadow} was for; always true when the pack's shadow pass is not limited to the view.
     */
    public boolean mayShadowView(float minX, float minY, float minZ, float maxX, float maxY, float maxZ) {
        return shadowPickCull.mayShadowView(minX, minY, minZ, maxX, maxY, maxZ);
    }

    /** Sections with block entities the shadow pass reaches, as of the last {@link #prepareShadow}. */
    public ObjectArrayList<RenderSection> shadowBlockEntitySections() {
        return shadowBlockEntitySections;
    }

    private static boolean sameRotation(Matrix4f a, Matrix4f b, float turn) {
        for (int c = 0; c < 3; c++) {
            for (int r = 0; r < 3; r++) {
                if (Math.abs(a.get(c, r) - b.get(c, r)) > turn) {
                    return false;
                }
            }
        }
        return true;
    }

    /**
     * Draws one layer of the shadow pass with {@code shader} (a pack's {@code shadow} program compiled
     * for this renderer's vertex). The caller has set up the layer's RenderType state.
     */
    public void drawShadowLayer(TerrainLayer layer, Vec3 camera, net.minecraft.client.renderer.ShaderInstance shader,
                                Matrix4f modelView, Matrix4f projection) {
        int l = layer.ordinal();
        boolean any = false;
        for (int r = 0, n = shadowRegions.size(); r < n && !any; r++) {
            any = shadowCount[r * TerrainLayer.COUNT + l] > 0;
        }
        if (!any) {
            return;
        }
        gpu.selectCommands(true);
        try {
            gpu.beginPackLayer(shader, modelView, projection, null);
            for (int r = 0, n = shadowRegions.size(); r < n; r++) {
                int count = shadowCount[r * TerrainLayer.COUNT + l];
                if (count == 0) {
                    continue;
                }
                RenderRegion region = shadowRegions.get(r);
                gpu.drawRegion((float) (region.originX() - camera.x), (float) (region.originY() - camera.y),
                        (float) (region.originZ() - camera.z), shadowFirst[r * TerrainLayer.COUNT + l], count);
                shadowRegionDraws++;
            }
            gpu.endLayer();
        } finally {
            gpu.selectCommands(false);
        }
    }

    // ================================================================== shadow cascades (Aetherion's own pack format)

    private final CascadeTerrain cascades = new CascadeTerrain();

    /** How far outside the picture a shadow still counts: soft edges, and what the hand and the light rays read. */
    private static final float CASCADE_VIEW_SLACK = 2.0F;

    /**
     * Limits the next {@link #drawCascade} to what can cast a shadow into the picture of this camera; nulls: no limit.
     *
     * @param lightView the cascade's model view
     */
    public void limitCascade(@Nullable Matrix4f viewModelView, @Nullable Matrix4f viewProjection, Matrix4f lightView) {
        cascades.view.set(viewModelView, viewProjection, lightView, 0.0F, CASCADE_VIEW_SLACK, 0.0F);
    }

    /** Whether the shadow of a box (relative to the camera) may fall into the picture given to {@link #limitCascade}. */
    public boolean mayShadowCascade(float minX, float minY, float minZ, float maxX, float maxY, float maxZ) {
        return cascades.view.mayShadowView(minX, minY, minZ, maxX, maxY, maxZ);
    }

    /**
     * Draws the reachable terrain that casts shadows into one cascade.
     *
     * @param sides   the cascade's box seen from the light, for positions relative to the camera
     * @param toLight unit vector; faces turned away from it cast the same shadow as those that are not
     * @return the number of sections drawn
     */
    public int drawCascade(Vec3 camera, org.joml.FrustumIntersection sides, org.joml.Vector3f toLight, Matrix4f modelView,
                           Matrix4f projection, TerrainGpu.CompactProgram solid, TerrainGpu.CompactProgram cutout) {
        return gpu.extended ? 0 : cascades.draw(gpu, reachableRegions, camera, sides, toLight, modelView, projection, solid, cutout);
    }

    /** Sections with chests, signs and the like the last {@link #drawCascade} reached. */
    public java.util.List<RenderSection> cascadeBlockEntities() {
        return cascades.blockEntitySections;
    }

    /** Changes with everything that changes what is drawn or where it lies. */
    public int geometryVersion() {
        return geometryVersion;
    }

    // ================================================================== vanilla hooks

    public ObjectArrayList<RenderSection> visibleSections() {
        return visible;
    }

    public void markDirty(int x, int y, int z, boolean important) {
        snapshots.changed(x, z); // also when the section itself is unknown: its neighbours read the column
        RenderSection section = sections.get(SectionPos.asLong(x, y, z));
        if (section != null) {
            if (!section.relevant()) {
                geometryVersion++; // not in the visible list so far
            }
            section.markDirty(important);
            scheduleWork = true;
        }
    }

    /**
     * Secondary worlds: applies what the world's {@code DetachedLevelRenderer} recorded since last frame.
     * Primary worlds get the same calls directly from vanilla's LevelRenderer hooks.
     */
    public void applyChanges(com.NiceMan9018.AetherionCore.aetherion_core.world.SectionDirtyTracker tracker) {
        it.unimi.dsi.fastutil.longs.LongSet dirty = tracker.view();
        if (!dirty.isEmpty()) {
            it.unimi.dsi.fastutil.longs.LongIterator it = dirty.iterator();
            while (it.hasNext()) {
                long key = it.nextLong();
                markDirty(SectionPos.x(key), SectionPos.y(key), SectionPos.z(key), false);
            }
            dirty.clear();
        }
        if (tracker.consumeChunksChanged()) {
            invalidateGraph();
        }
    }

    public FogParams frameFog() {
        return fog;
    }

    public void invalidateGraph() {
        graphDirty = true;
        scheduleWork = true;
    }

    public void onChunkUnloaded(int x, int z) {
        for (int y = level.getMinSection(); y < level.getMaxSection(); y++) {
            RenderSection section = sections.get(SectionPos.asLong(x, y, z));
            if (section != null) {
                remove(section);
            }
        }
    }

    /**
     * Sections with geometry within one section of the camera that are not in the visible list. The
     * occlusion search and the frustum test both exempt those, so this must be 0 once they are built.
     */
    public int missingForeground() {
        it.unimi.dsi.fastutil.objects.ReferenceOpenHashSet<RenderSection> shown = new it.unimi.dsi.fastutil.objects.ReferenceOpenHashSet<>(visible);
        int missing = 0;
        for (int dx = -1; dx <= 1; dx++) {
            for (int dy = -1; dy <= 1; dy++) {
                for (int dz = -1; dz <= 1; dz++) {
                    RenderSection section = sections.get(SectionPos.asLong(cameraSectionX + dx, cameraSectionY + dy,
                            cameraSectionZ + dz));
                    if (section != null && section.built && section.hasGeometry() && !shown.contains(section)) {
                        missing++;
                    }
                }
            }
        }
        return missing;
    }

    /**
     * Entity culling (7.4): true when every section the entity's culling box touches is known and was
     * not reached by the last occlusion search, so terrain hides it. Anything uncertain stays drawn:
     * sections outside the world or not tracked, boxes over 64 sections, and entities seen through
     * walls or tied to others (players and named entities: their names show through walls; glowing;
     * leashed; vehicles; the camera entity; {@code noCulling}).
     */
    public boolean entityOccluded(net.minecraft.world.entity.Entity entity) {
        if (searchStamp < 0L || !mayHide(entity)) {
            return false;
        }
        net.minecraft.world.phys.AABB box = entity.getBoundingBoxForCulling().inflate(0.5);
        if (box.hasNaN() || !boxOccluded(box.minX, box.minY, box.minZ, box.maxX, box.maxY, box.maxZ)) {
            return false;
        }
        stats.entitiesOccluded++;
        occludedEntityIds.add(entity.getId());
        return true;
    }

    private boolean mayHide(net.minecraft.world.entity.Entity entity) {
        return AetherionConfig.entityCulling && !entity.noCulling
                && !(entity instanceof net.minecraft.world.entity.player.Player) && !entity.hasCustomName()
                && !entity.isVehicle() && entity != minecraft.getCameraEntity() && !minecraft.shouldEntityAppearGlowing(entity)
                && !(entity instanceof net.minecraft.world.entity.Leashable leashable && leashable.getLeashHolder() != null);
    }

    /**
     * True when every section the box touches is tracked and was not reached by the last occlusion
     * search, so terrain hides everything in it (entity culling 7.4, particle culling P.3). Anything
     * uncertain is not hidden: no search yet, sections outside the world or not tracked, boxes over
     * 64 sections.
     */
    public boolean boxOccluded(double minX, double minY, double minZ, double maxX, double maxY, double maxZ) {
        if (searchStamp < 0L) {
            return false;
        }
        int x0 = SectionPos.posToSectionCoord(minX), x1 = SectionPos.posToSectionCoord(maxX);
        int y0 = SectionPos.posToSectionCoord(minY), y1 = SectionPos.posToSectionCoord(maxY);
        int z0 = SectionPos.posToSectionCoord(minZ), z1 = SectionPos.posToSectionCoord(maxZ);
        if ((long) (x1 - x0 + 1) * (y1 - y0 + 1) * (z1 - z0 + 1) > 64L
                || y0 < level.getMinSection() || y1 >= level.getMaxSection()) {
            return false;
        }
        long stamp = searchStamp;
        for (int x = x0; x <= x1; x++) {
            for (int y = y0; y <= y1; y++) {
                for (int z = z0; z <= z1; z++) {
                    RenderSection section = sections.get(SectionPos.asLong(x, y, z));
                    if (section == null || section.searchStamp >= stamp) {
                        return false;
                    }
                }
            }
        }
        return true;
    }

    /** The stamp of the last occlusion search (changes when a new search ran); -1 before the first. */
    public long searchStamp() {
        return searchStamp;
    }

    /** The section at these section coordinates, if tracked (self-test). */
    @org.jetbrains.annotations.Nullable
    public RenderSection section(int x, int y, int z) {
        return sections.get(SectionPos.asLong(x, y, z));
    }

    public boolean isSectionBuilt(BlockPos pos) {
        RenderSection section = sections.get(SectionPos.asLong(pos));
        return section != null && section.built;
    }

    public int renderedSections() {
        int count = 0;
        for (int i = 0, n = visible.size(); i < n; i++) {
            if (visible.get(i).hasGeometry()) {
                count++;
            }
        }
        return count;
    }

    /** True when nothing visible is waiting to be meshed or uploaded. */
    public boolean isIdle() {
        if (inFlight.get() > 0 || queuedResults() > 0 || searching) {
            return false;
        }
        for (int i = 0, n = visible.size(); i < n; i++) {
            if (visible.get(i).dirty) {
                return false;
            }
        }
        return true;
    }

    /**
     * Visible sections that have never been meshed. Unlike {@link #isIdle} this reaches zero in a world
     * that keeps changing (a ticking secondary world re-dirties sections all the time).
     */
    public int unbuiltVisible() {
        int count = 0;
        for (int i = 0, n = visible.size(); i < n; i++) {
            if (!visible.get(i).built) {
                count++;
            }
        }
        return count;
    }

    /** Why {@link #isIdle} is false: counts of visible dirty sections by the reason they wait. */
    public String idleDiagnostics() {
        int dirty = 0, noChunk = 0, noLight = 0, noNeighbours = 0;
        ClientChunkCache chunks = level.getChunkSource();
        for (int i = 0, n = visible.size(); i < n; i++) {
            RenderSection s = visible.get(i);
            if (!s.dirty) {
                continue;
            }
            dirty++;
            if (!chunks.hasChunk(s.x, s.z)) {
                noChunk++;
            } else if (!level.getLightEngine().lightOnInSection(SectionPos.of(s.x, s.y, s.z))) {
                noLight++;
            } else if (!(chunks.hasChunk(s.x - 1, s.z) && chunks.hasChunk(s.x + 1, s.z)
                    && chunks.hasChunk(s.x, s.z - 1) && chunks.hasChunk(s.x, s.z + 1))) {
                noNeighbours++;
            }
        }
        return String.format(Locale.ROOT, "inFlight %d, queued %d, visible %d, never built %d, dirty %d (no chunk %d, no light %d, no neighbours %d), built total %d",
                inFlight.get(), queuedResults(), visible.size(), unbuiltVisible(), dirty, noChunk, noLight, noNeighbours, stats.builtTotal);
    }

    public int pendingBuilds() {
        return inFlight.get();
    }

    public int queuedResults() {
        synchronized (resultLock) {
            return results.size();
        }
    }

    public int workerThreads() {
        return workers.threadCount();
    }

    /** Vertices per section that holds a mesh, and the sections the last visibility search reached. */
    public record GeometrySnapshot(it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap vertices,
                                   it.unimi.dsi.fastutil.longs.LongOpenHashSet reachable) {
    }

    /** For the memory diagnosis (self-test, {@code -PterrainMemory}). */
    public GeometrySnapshot geometrySnapshot() {
        var vertices = new it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap();
        for (RenderSection section : sections.values()) {
            if (section.allocCount > 0) {
                vertices.put(section.key, section.allocCount);
            }
        }
        var reached = new it.unimi.dsi.fastutil.longs.LongOpenHashSet(reachable.size());
        for (int i = 0, n = reachable.size(); i < n; i++) {
            reached.add(reachable.get(i).key);
        }
        return new GeometrySnapshot(vertices, reached);
    }

    /** Share of all vertices held by sections the last visibility search did not reach (self-test). */
    public double unreachableShare() {
        long all = 0;
        long cutOff = 0;
        for (RenderSection section : sections.values()) {
            all += section.allocCount;
            cutOff += reached(section) ? 0 : section.allocCount;
        }
        return all == 0 ? 0.0 : cutOff / (double) all;
    }

    public long arenaUsedBytes() {
        return gpu.arena.usedBytes();
    }

    public long arenaCapacityBytes() {
        return gpu.arena.capacityBytes();
    }

    public String statistics() {
        return String.format(Locale.ROOT, "C: %d/%d (Aetherion %s) D: %d, B: %d, U: %d",
                stats.visible, stats.known, gpu.tier == GlCapabilities.Tier.MODERN ? "GL4.5" : "GL3.3",
                lastRadius, inFlight.get(), queuedResults());
    }

    @Override
    public void close() {
        synchronized (resultLock) {
            closed = true;
            MeshResult result;
            while ((result = results.poll()) != null) {
                result.free();
            }
        }
        for (RenderSection section : sections.values()) {
            section.removed = true;
            section.version++;
            if (section.translucentData != 0L) {
                MemoryUtil.nmemFree(section.translucentData);
                section.translucentData = 0L;
            }
        }
        sections.clear();
        regions.clear();
        searching = false;
        MemoryUtil.nmemFree(sortScratch);
        sortScratch = 0L;
        gpu.close();
        if (primary == this) {
            primary = null;
        }
    }
}
