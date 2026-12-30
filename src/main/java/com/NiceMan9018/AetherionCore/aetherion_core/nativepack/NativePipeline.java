package com.NiceMan9018.AetherionCore.aetherion_core.nativepack;

import com.NiceMan9018.AetherionCore.aetherion_core.chunk.TerrainLayer;
import com.NiceMan9018.AetherionCore.aetherion_core.chunk.TerrainRenderer;
import com.NiceMan9018.AetherionCore.aetherion_core.debug.StageProfiler;
import com.NiceMan9018.AetherionCore.aetherion_core.gpu.vertex.TerrainFormat;
import com.NiceMan9018.AetherionCore.aetherion_core.shader.geometry.GbufferRouting;
import com.NiceMan9018.AetherionCore.aetherion_core.shader.geometry.RenderPhase;
import com.NiceMan9018.AetherionCore.aetherion_core.shader.pipeline.FramebufferBinding;
import com.NiceMan9018.AetherionCore.aetherion_core.shader.pipeline.ProgramWarmup;
import com.NiceMan9018.AetherionCore.aetherion_core.shader.uniform.UniformValues;
import com.NiceMan9018.AetherionCore.aetherion_core.shader.pipeline.PackPipelines;
import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.shaders.ProgramManager;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.mojang.logging.LogUtils;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;
import javax.annotation.Nullable;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Vector4f;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL11C;
import org.lwjgl.opengl.GL20C;
import org.lwjgl.opengl.GL30C;
import org.slf4j.Logger;

/**
 * A pack at work: solid things are drawn into its own targets, passes turn them into a lit picture, water, clouds
 * and weather are drawn over that, and last passes bring it to the screen. Render thread.
 *
 * <p>Worlds behind portals go the same way, one after the other, into the same targets, each in its own pixels only.
 * Those are marked in the stencil. The player's world leaves them alone when it is lit, and the last passes see one
 * picture.
 */
final class NativePipeline implements AutoCloseable {
    private static final Logger LOGGER = LogUtils.getLogger();

    /** What the world's draws are for right now; the first part of the keys in the manifest's {@code geometry}. */
    enum Step {
        SHADOW, OPAQUE, FORWARD;

        final String key = name().toLowerCase(Locale.ROOT);
    }

    /** @param layerAt where its uniform {@code layer} is, or -1: which layer of a target with three dimensions it draws */
    private record ScreenPass(PackManifest.Pass pass, int program, int layerAt, boolean portals) {
    }

    /** @param cutoff of the terrain's alpha test, 0 for none and for the game's draws, which tell with each */
    private record GeometryKey(Step step, DrawKind kind, @Nullable VertexFormat format, float cutoff) {
    }

    final NativePack pack;
    private final PackTextures textures;
    private final List<ScreenPass> passes = new ArrayList<>();
    /** The targets with a world's lit picture: water and the like are drawn over it there. */
    private final Set<String> pictures = new HashSet<>();
    /** Gives the pixels of a world behind a portal their first values. */
    private final int startProgram;
    private final Map<GeometryKey, GeometryShader> geometry = new HashMap<>();
    /** Per shader of the game and situation: which of {@link #geometry} draws it; {@link #KEEP}: its own. */
    private final Map<ShaderInstance, Object[]> routes = new IdentityHashMap<>();
    private static final Object KEEP = new Object();
    private final Map<GeometryKey, TerrainShader> terrain = new HashMap<>();
    /** Programs still to be made before anything needs them, see {@link #prepareNext}, and the first one while it is compiled. */
    private final Set<GeometryKey> ahead = new LinkedHashSet<>();
    @Nullable
    private ProgramWarmup.Key underWay;
    /** Those that are ready and that nothing has needed yet. */
    private final Map<GeometryKey, Integer> ready = new HashMap<>();
    /** Programs a draw had to wait for after all should have been ready (self-test). */
    static int missed;
    private final int emptyVertexArray = GL30C.glGenVertexArrays();
    private final boolean readsSolidDepth;
    /** {@code textureGather} is newer than OpenGL 3.3, but nearly every graphics card has it; {@code common.glsl} can do without. */
    private final boolean canGather = GL.getCapabilities().GL_ARB_texture_gather && GL.getCapabilities().GL_ARB_gpu_shader5;

    /** The worlds seen lately. A world is the same object before and after the player walks into it. */
    private final Map<ClientLevel, WorldView> views = new IdentityHashMap<>();
    /** This frame's worlds behind portals, in the order they are drawn. */
    private final List<WorldView> shown = new ArrayList<>();
    /** The player's world, and the one that is drawn right now. */
    @Nullable
    private WorldView home;
    @Nullable
    private WorldView view;
    /** The worlds behind portals are drawn: solid things that follow stand in front of them. */
    private boolean inFront;

    private Step step = Step.OPAQUE;
    private boolean hand;
    private RenderTarget main;
    private int mainDepth;
    /** Of the world drawn now. */
    private int depthTexture;
    private int width;
    private int height;
    private boolean stencil;
    private int framebufferVersion;
    /** The tables of the setup passes are there. */
    private boolean setUp;
    private int frames;
    /** Last frame's pictures are not there. */
    private boolean fresh;
    /** How far this frame is shifted, in pixels. */
    private float jitterX;
    private float jitterY;

    NativePipeline(NativePack pack) {
        this.pack = pack;
        PackManifest manifest = pack.manifest();
        textures = new PackTextures(manifest);
        textures.checkUnits();
        try {
            manifest.geometry().forEach((key, program) -> {
                textures.use(program.inputs());
                textures.use(program.outputs());
                for (String output : program.outputs()) {
                    if (!textures.fullSize(output) || output.equals(PackManifest.SCREEN)) {
                        throw new IllegalArgumentException("geometry." + key + " cannot draw into " + output + ": it needs a target of the screen's size");
                    }
                }
                if (key.split("\\.")[0].equals(Step.FORWARD.key)) {
                    pictures.addAll(program.outputs());
                }
            });
            planAhead();
            prepareNext(); // compiled by another thread, if there is one, while this one makes the passes
            for (PackManifest.Pass pass : manifest.passes()) {
                boolean portals = PackManifest.PORTALS.equals(pass.condition());
                if (portals || PackManifest.holds(pass.condition(), pack.defines(), "pass " + pass.name())) {
                    textures.use(pass.inputs());
                    textures.use(pass.outputs());
                    int program = GlProgram.link(text(pack, textures, pass, canGather));
                    passes.add(new ScreenPass(pass, program, GL20C.glGetUniformLocation(program, "layer"), portals));
                    if (portals) {
                        pictures.addAll(pass.outputs());
                    }
                }
            }
            startProgram = GlProgram.link(startText(pack, textures));
        } catch (RuntimeException e) {
            close();
            throw e;
        }
        readsSolidDepth = Stream.concat(manifest.geometry().values().stream().map(PackManifest.Geometry::inputs),
                manifest.passes().stream().map(PackManifest.Pass::inputs)).anyMatch(inputs -> inputs.contains(PackManifest.SOLID_DEPTH));
    }

    // ---- programs -------------------------------------------------------------------------------

    /** A program before OpenGL sees it. */
    record Text(String name, ShaderText.Assembled vertex, ShaderText.Assembled fragment, Map<String, Integer> units) {
    }

    static Text text(NativePack pack, PackTextures textures, PackManifest.Pass pass, boolean canGather) {
        ShaderText.Assembled vertex = new ShaderText(pack.files(), Map.of()).engineFile("pass.vert");
        ShaderText.Assembled fragment = fragment(pack, canGather).define(pass.defines()).define("FRAGMENT_STAGE")
                .line(FrameBlock.glsl()).line(textures.declare(pass.inputs())).line(textures.declareOutputs(pass.outputs()))
                .line("in vec2 uv;").line("uniform int layer;")
                .engine("common.glsl").file(pass.fragment());
        return new Text("pass " + pass.name(), vertex, fragment, textures.units(pass.inputs()));
    }

    static Text startText(NativePack pack, PackTextures textures) {
        return new Text("the first values", new ShaderText(pack.files(), Map.of()).engineFile("pass.vert"),
                new ShaderText(pack.files(), Map.of()).line(textures.declareOutputs(textures.started()))
                        .line("void main() {\n" + textures.startValues() + "    gl_FragDepth = 1.0;\n}").done(), Map.of());
    }

    private static ShaderText fragment(NativePack pack, boolean canGather) {
        ShaderText fragment = new ShaderText(pack.files(), pack.defines());
        return !canGather ? fragment : fragment.line("#extension GL_ARB_texture_gather : enable")
                .line("#extension GL_ARB_gpu_shader5 : enable").define("HAS_GATHER");
    }

    @Nullable
    static PackManifest.Geometry declared(NativePack pack, Step step, DrawKind kind) {
        PackManifest.Geometry own = pack.manifest().geometry().get(step.key + "." + kind.key());
        return own != null ? own : pack.manifest().geometry().get(step.key);
    }

    /** What is drawn in each part of a frame, most needed first. Anything rarer is made when it is needed. */
    private static final Map<Step, List<DrawKind>> USUAL = Map.of(
            Step.OPAQUE, List.of(DrawKind.TERRAIN, DrawKind.ENTITY, DrawKind.PARTICLE, DrawKind.LINES, DrawKind.TEXT, DrawKind.GLOW,
                    DrawKind.GLINT, DrawKind.CRUMBLING, DrawKind.END_PORTAL),
            Step.SHADOW, List.of(DrawKind.TERRAIN, DrawKind.ENTITY, DrawKind.TEXT, DrawKind.GLOW, DrawKind.GLINT, DrawKind.LINES,
                    DrawKind.END_PORTAL),
            Step.FORWARD, List.of(DrawKind.TRANSLUCENT_TERRAIN, DrawKind.WEATHER, DrawKind.PARTICLE, DrawKind.ENTITY, DrawKind.GLINT));

    private void planAhead() {
        // Water first: it is the largest, and the second frame may need it already. Intel's driver took 1.7 s for it.
        if (declared(pack, Step.FORWARD, DrawKind.TRANSLUCENT_TERRAIN) != null) {
            ahead.add(new GeometryKey(Step.FORWARD, DrawKind.TRANSLUCENT_TERRAIN, null, TerrainLayer.TRANSLUCENT.alphaCutoff));
        }
        for (Step when : List.of(Step.OPAQUE, Step.SHADOW, Step.FORWARD)) {
            for (DrawKind kind : when == Step.SHADOW && !hasShadows() ? List.<DrawKind>of() : USUAL.get(when)) {
                if (declared(pack, when, kind) == null) {
                    continue;
                }
                for (TerrainLayer layer : TerrainLayer.VALUES) {
                    if (kind == kindOf(layer)) {
                        ahead.add(new GeometryKey(when, kind, null, layer.alphaCutoff));
                    }
                }
                for (String name : DrawKind.shaders()) {
                    ShaderInstance shader = Minecraft.getInstance().gameRenderer.getShader(name);
                    if (shader != null && kind == DrawKind.of(name, kind == DrawKind.WEATHER ? RenderPhase.WEATHER : RenderPhase.NONE)) {
                        ahead.add(new GeometryKey(when, kind, shader.getVertexFormat(), 0.0F));
                    }
                }
            }
        }
    }

    /**
     * The first water, particle or mob would have to wait for its program: 30 ms where the driver has not seen the pack
     * before. So those are compiled one after the other while the pack runs already, by a thread of their own if there can
     * be one.
     */
    private void prepareNext() {
        if (ahead.isEmpty()) {
            return;
        }
        GeometryKey next = ahead.iterator().next();
        if (underWay == null) {
            underWay = GlProgram.key(text(next));
            ProgramWarmup.start(underWay);
        } else if (ProgramWarmup.done(underWay)) {
            ready.put(next, program(next));
            if (ahead.isEmpty()) {
                LOGGER.info("{}: all geometry programs ready after {} frames", pack.name(), frames);
            }
        }
    }

    private Text text(GeometryKey key) {
        return text(pack, textures, declared(pack, key.step, key.kind), key.step, key.kind,
                key.format == null ? null : key.format.getElementAttributeNames(), key.cutoff, canGather);
    }

    /** The linked program, now the caller's. */
    private int program(GeometryKey key) {
        Integer made = ready.remove(key);
        if (made != null) {
            return made;
        }
        int program = 0;
        if (underWay != null && key.equals(ahead.iterator().next())) {
            long start = System.nanoTime();
            program = ProgramWarmup.take(underWay);
            underWay = null;
            long waited = (System.nanoTime() - start) / 1_000_000L;
            if (waited >= 100L) {
                LOGGER.info("{}: waited {} ms for the program of {}", pack.name(), waited, key);
            }
        } else if (ahead.isEmpty()) {
            missed++;
            LOGGER.info("{}: {} was not made ahead", pack.name(), key);
        }
        ahead.remove(key);
        if (program == 0) {
            return GlProgram.link(text(key)); // or says what is wrong with it
        }
        GlProgram.connect(program, textures.units(declared(pack, key.step, key.kind).inputs()));
        return program;
    }

    /**
     * @param attributes the names the game has for what a vertex carries, in their order; null for Aetherion's terrain
     * @param cutoff     of the terrain's alpha test, 0 for none
     */
    static Text text(NativePack pack, PackTextures textures, PackManifest.Geometry program, Step step, DrawKind kind,
                     @Nullable List<String> attributes, float cutoff, boolean canGather) {
        String name = step.key + " " + kind.key();
        ShaderText vertex = new ShaderText(pack.files(), pack.defines()).define(program.defines());
        ShaderText fragment = fragment(pack, canGather).define(program.defines());
        for (ShaderText stage : List.of(vertex, fragment)) {
            stage.define("STAGE_" + step.name()).define(kind.define()).define(stage == vertex ? "VERTEX_STAGE" : "FRAGMENT_STAGE");
            if (attributes == null) {
                stage.define("VERTEX_TERRAIN");
                if (cutoff > 0.0F) {
                    stage.define(Map.of("ALPHA_TEST", Float.toString(cutoff)));
                }
            } else {
                for (String attribute : attributes) {
                    if (ATTRIBUTE_DEFINES.containsKey(attribute)) {
                        stage.define(ATTRIBUTE_DEFINES.get(attribute));
                    }
                }
            }
            stage.line(FrameBlock.glsl());
        }
        if (attributes != null) {
            vertex.line(declareAttributes(attributes));
        }
        vertex.engine("common.glsl").engine("vertex.glsl");
        fragment.line(textures.declare(program.inputs())).line(textures.declareOutputs(program.outputs()))
                .engine("common.glsl").engine("fragment.glsl");
        return new Text(name, vertex.file(program.vertex()), fragment.file(program.fragment()), textures.units(program.inputs()));
    }

    private static final Map<String, String> ATTRIBUTE_DEFINES = Map.of("Color", "HAS_COLOR", "UV0", "HAS_UV", "UV1", "HAS_OVERLAY",
            "UV2", "HAS_LIGHT", "Normal", "HAS_NORMAL");
    private static final Map<String, String> ATTRIBUTE_TYPES = Map.of("Position", "vec3", "Color", "vec4", "UV0", "vec2", "UV1", "ivec2",
            "UV2", "ivec2", "Normal", "vec3");

    private static String declareAttributes(List<String> names) {
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < names.size(); i++) {
            String type = ATTRIBUTE_TYPES.get(names.get(i));
            if (type != null) {
                out.append("layout(location = ").append(i).append(") in ").append(type).append(' ').append(names.get(i)).append(";\n");
            }
        }
        return out.toString();
    }

    /** The pack's program for a shader of the game, or null to keep the game's. */
    @Nullable
    ShaderInstance shaderFor(ShaderInstance vanilla, RenderPhase phase) {
        Object[] known = routes.computeIfAbsent(vanilla, v -> new Object[Step.values().length * 2]);
        int situation = step.ordinal() * 2 + (phase == RenderPhase.WEATHER ? 1 : 0);
        Object route = known[situation];
        if (route == null) {
            GeometryShader found = find(vanilla, phase);
            route = known[situation] = found == null ? KEEP : found;
        }
        if (route == KEEP) {
            return null;
        }
        GeometryShader shader = (GeometryShader) route;
        shader.alphaCutoff = GbufferRouting.alphaCutoff(vanilla.getName());
        return shader;
    }

    @Nullable
    private GeometryShader find(ShaderInstance vanilla, RenderPhase phase) {
        DrawKind kind = DrawKind.of(vanilla.getName(), phase);
        PackManifest.Geometry program = kind == null ? null : declared(pack, step, kind);
        if (program == null) {
            return null;
        }
        VertexFormat format = vanilla.getVertexFormat();
        return geometry.computeIfAbsent(new GeometryKey(step, kind, format, 0.0F),
                key -> GeometryShader.wrap(program(key), format, this, kind, program.outputs()));
    }

    /** The pack's program for a terrain layer drawn now, or null for Aetherion's own. */
    @Nullable
    TerrainShader terrain(TerrainLayer layer) {
        PackManifest.Geometry program = declared(pack, step, kindOf(layer));
        return program == null ? null : terrain.computeIfAbsent(new GeometryKey(step, kindOf(layer), null, layer.alphaCutoff),
                key -> new TerrainShader(program(key), this, program.outputs()));
    }

    private static DrawKind kindOf(TerrainLayer layer) {
        return layer == TerrainLayer.TRANSLUCENT || layer == TerrainLayer.TRIPWIRE ? DrawKind.TRANSLUCENT_TERRAIN : DrawKind.TERRAIN;
    }

    TerrainShader shadowTerrain(boolean cutout) {
        return terrain.computeIfAbsent(new GeometryKey(Step.SHADOW, DrawKind.TERRAIN, null, cutout ? TerrainLayer.CUTOUT.alphaCutoff : 0.0F), key -> {
            if (declared(pack, Step.SHADOW, DrawKind.TERRAIN) == null) {
                throw new IllegalArgumentException("the pack has shadow cascades but no geometry.shadow");
            }
            return new TerrainShader(program(key), this, List.of());
        });
    }

    // ---- draws ----------------------------------------------------------------------------------

    /** Binds what the next draw goes into. */
    void bindTargets(List<String> outputs) {
        if (step == Step.SHADOW) {
            bindShadows();
        } else {
            bind(textures.framebuffer(outputs, depthTexture, stencil, 0));
        }
    }

    void bindForDraw(GeometryShader shader) {
        if (step == Step.SHADOW) {
            bindShadows();
            return;
        }
        if (shader.framebufferVersion != framebufferVersion) {
            shader.framebuffer = textures.framebuffer(shader.outputs, depthTexture, stencil, 0);
            shader.framebufferVersion = framebufferVersion;
        }
        bind(shader.framebuffer);
    }

    private void bindShadows() { // they set the viewport themselves
        int framebuffer = view.shadows.framebuffer();
        if (!FramebufferBinding.isBound(framebuffer)) {
            GlStateManager._glBindFramebuffer(GL30C.GL_FRAMEBUFFER, framebuffer);
        }
    }

    /** With its viewport: the game clears its other targets, as large as the window, in the middle of the level. */
    private void bind(int framebuffer) {
        if (!FramebufferBinding.isBound(framebuffer)) {
            GlStateManager._glBindFramebuffer(GL30C.GL_FRAMEBUFFER, framebuffer);
            GlStateManager._viewport(0, 0, width, height);
        }
    }

    boolean namesMobs() {
        return step != Step.SHADOW && !pack.manifest().mobs().isEmpty();
    }

    /** Whether a target holds whole numbers instead of a colour. */
    boolean holdsNumbers(String target) {
        return textures.holdsNumbers(target);
    }

    int width() {
        return width;
    }

    int height() {
        return height;
    }

    boolean drawsHand() {
        return hand;
    }

    void drawsHand(boolean now) {
        hand = now;
    }

    // ---- the frame ------------------------------------------------------------------------------

    /** The next frame. What is kept of the player's world comes back, to be filled with its values. */
    WorldView startFrame(ClientLevel level, Vec3 eye) {
        frames++;
        shown.clear();
        inFront = false;
        WorldView before = home;
        home = view(level);
        if (before != null && before != home) {
            home.values.followClock(before.values);
        }
        home.showEverywhere();
        home.start(frames, eye);
        views.values().removeIf(known -> {
            boolean old = frames - known.lastFrame() > KEPT_FRAMES;
            if (old) {
                known.close();
            }
            return old;
        });
        return home;
    }

    /** The same for a world behind a portal in this frame. */
    WorldView startFar(ClientLevel level, Vec3 eye) {
        WorldView far = view(level);
        far.start(frames, eye);
        return far;
    }

    /** What is known about a world that is not drawn is kept for so long. */
    private static final int KEPT_FRAMES = 200;

    private WorldView view(ClientLevel level) {
        return views.computeIfAbsent(level, unknown -> {
            WorldView made = new WorldView();
            made.values.sunPathRotation = pack.manifest().sunTilt().with(pack.defines());
            return made;
        });
    }

    /** The player left the game's world. */
    void forgetWorlds() {
        views.values().forEach(WorldView::close);
        views.clear();
        shown.clear();
        home = null;
        view = null;
    }

    /** The player's world, whose values are known by now, all but the fog. */
    void beginLevel(RenderTarget target) {
        main = target;
        step = Step.OPAQUE;
        hand = false;
        if (mainDepth != target.getDepthTextureId() || width != target.width || height != target.height
                || stencil != target.isStencilEnabled()) {
            mainDepth = target.getDepthTextureId();
            width = target.width;
            height = target.height;
            stencil = target.isStencilEnabled();
            PackTextures.bind(PackTextures.DEPTH_UNIT, GL11C.GL_TEXTURE_2D, mainDepth);
            int format = GL11C.glGetTexLevelParameteri(GL11C.GL_TEXTURE_2D, 0, GL11C.GL_TEXTURE_INTERNAL_FORMAT);
            PackTextures.restoreUnit();
            textures.resize(width, height, format);
            textures.forgetFramebuffers();
        }
        if (textures.keepsAny()) {
            textures.swapKept();
        }
        fresh = textures.takeFresh();
        if (pack.manifest().jitter()) {
            int at = frames % JITTER_FRAMES + 1;
            jitterX = halton(at, 2) - 0.5F;
            jitterY = halton(at, 3) - 0.5F;
        }
        textures.bindAll();
        textures.clear(false);
        use(home);
        fill();
        if (!setUp) {
            setUp = true;
            run(PackManifest.Stage.SETUP);
        }
        run(PackManifest.Stage.START);
    }

    /** What is drawn from now on is about this world. */
    private void use(WorldView world) {
        view = world;
        depthTexture = world.behindPortal() ? textures.farDepth() : mainDepth;
        framebufferVersion++;
        world.frame.bind();
        textures.bindWorld(depthTexture, world.shadows);
    }

    private void fill() {
        view.frame.fill(view.values, width, height, jitterX, jitterY, view.continued() && !fresh);
        view.placePortals();
        view.frame.noCascades(); // until this frame's are known
        view.frame.upload();
    }

    /** A projection of the game's, shifted like all that is drawn in this frame. */
    Matrix4f shifted(Matrix4f projection) {
        return new Matrix4f().translation(2.0F * jitterX / width, 2.0F * jitterY / height, 0.0F).mul(projection);
    }

    private static final int JITTER_FRAMES = 16;

    /** Evenly spread numbers from 0 to 1, the same ones every time. */
    static float halton(int index, int base) {
        float result = 0.0F;
        float share = 1.0F;
        for (int i = index; i > 0; i /= base) {
            share /= base;
            result += share * (i % base);
        }
        return result;
    }

    /** Once the terrain knows what it draws this frame, before it draws anything. */
    void renderShadows(TerrainRenderer terrain, Vec3 camera, float partialTick) {
        UniformValues values = view.values;
        FrameBlock frame = view.frame;
        frame.fog(values);
        if (!values.hasSkyLight || !hasShadows()) {
            frame.upload();
            return;
        }
        if (view.shadows == null) {
            view.shadows = new ShadowCascades(pack.shadows());
            textures.bindWorld(depthTexture, view.shadows);
        }
        org.joml.Vector3f light = FrameBlock.sunDirection(values.celestialAngle, values.sunPathRotation);
        if (values.sunAngle > 0.5F) {
            light.negate();
        }
        view.shadows.prepare(camera, light, FrameBlock.skyAxis(values.sunPathRotation), values.far, terrain.geometryVersion(), frame);
        frame.upload();
        step = Step.SHADOW;
        String outerStage = StageProfiler.currentStage();
        StageProfiler.stage(view.behindPortal() ? "portal shadow maps" : "shadow maps");
        try {
            // Behind a portal both worlds' light is mixed on this side too, so nothing is left out there.
            view.shadows.draw(terrain, camera, partialTick, this,
                    view.behindPortal() || !PackPipelines.shadowViewCulling ? null : values);
        } finally {
            step = Step.OPAQUE;
            if (outerStage != null) {
                StageProfiler.stage(outerStage);
            }
        }
    }

    /** Everything solid of the world is drawn: light it. What follows is drawn over the lit picture. */
    void light() {
        inFront = false;
        String outerStage = StageProfiler.currentStage();
        StageProfiler.stage(view.behindPortal() ? "portal depth copy" : "depth copy");
        if (!view.behindPortal() && !shown.isEmpty()) {
            textures.copyMarks(main.frameBufferId, view.part(width, height));
        }
        if (readsSolidDepth) {
            textures.copySolidDepth(view.behindPortal() ? textures.farFramebuffer() : main.frameBufferId, view.part(width, height));
        }
        if (outerStage != null) {
            StageProfiler.stage(outerStage);
        }
        run(PackManifest.Stage.LIGHTING);
        step = Step.FORWARD;
    }

    /** Water, clouds and weather are there too. */
    void air() {
        run(PackManifest.Stage.AIR);
    }

    void finish() {
        air();
        run(PackManifest.Stage.FINISH);
        step = Step.OPAQUE;
        prepareNext();
    }

    // ---- worlds behind portals ------------------------------------------------------------------

    /**
     * A world behind a portal, whose values are known by now. Its pixels have its mark in the main stencil and the
     * portal's depth. All that is drawn is about this world until {@link #leave}.
     */
    void enter(WorldView world) {
        if (shown.isEmpty()) {
            textures.clearFar(readsSolidDepth);
        }
        shown.add(world);
        textures.copyMarks(main.frameBufferId, world.part(width, height));
        use(world);
        fill();
        textures.clear(true);
        clearPixels();
        run(PackManifest.Stage.START);
    }

    /** Nothing of the player's world is left where this one shows. */
    private void clearPixels() {
        GlStateManager._glBindFramebuffer(GL30C.GL_FRAMEBUFFER, textures.framebuffer(textures.started(), depthTexture, stencil, 0));
        GlStateManager._viewport(0, 0, width, height);
        RenderSystem.enableDepthTest();
        RenderSystem.depthFunc(GL11C.GL_ALWAYS);
        RenderSystem.depthMask(true);
        onlyPixels(GL11C.GL_EQUAL);
        cut(width, height);
        GL30C.glBindVertexArray(emptyVertexArray);
        ProgramManager.glUseProgram(startProgram);
        GL11C.glDrawArrays(GL11C.GL_TRIANGLES, 0, 3);
        RenderSystem.disableScissor();
        allPixels();
        RenderSystem.depthMask(false);
        RenderSystem.disableDepthTest();
    }

    /** The surface of a portal in the player's world, relative to the camera. */
    void addPortal(Vector4f plane) {
        home.addPortal(plane);
    }

    /** Back in the player's world. */
    void leave() {
        step = Step.OPAQUE;
        use(home);
    }

    /** After the last of them. */
    void afterPortals() {
        if (!shown.isEmpty()) {
            inFront = true;
            home.placePortals();
            home.frame.upload();
            textures.clear(true);
            run(PackManifest.Stage.START); // theirs have taken the place of the player's
        }
    }

    /** The game is about to delete this depth buffer, and may give the next one the same number. */
    boolean letGoOfDepth(int depth) {
        if (depth != mainDepth) {
            return false;
        }
        textures.forgetFramebuffers();
        framebufferVersion++;
        mainDepth = 0;
        return true;
    }

    /** Self-test. */
    boolean holdsDepth(int depth) {
        return textures.attached(depth);
    }

    /** After every step: which pixels the draws that follow reach. */
    void confineDraws() {
        if (view != null && view.behindPortal()) {
            onlyPixels(GL11C.GL_EQUAL);
        } else if (inFront) {
            GL11C.glEnable(GL11C.GL_STENCIL_TEST);
            GlStateManager._stencilMask(0xFF);
            GlStateManager._stencilOp(GL11C.GL_KEEP, GL11C.GL_KEEP, GL11C.GL_REPLACE);
            GlStateManager._stencilFunc(GL11C.GL_ALWAYS, 0, 0xFF);
        }
    }

    // ---- passes ---------------------------------------------------------------------------------

    /** Only pixels with the mark of the world drawn now, or only those without it. */
    private void onlyPixels(int comparison) {
        GL11C.glEnable(GL11C.GL_STENCIL_TEST);
        GlStateManager._stencilMask(0);
        GlStateManager._stencilOp(GL11C.GL_KEEP, GL11C.GL_KEEP, GL11C.GL_KEEP);
        GlStateManager._stencilFunc(comparison, view.mark(), 0xFF);
    }

    private static void allPixels() {
        GlStateManager._stencilFunc(GL11C.GL_ALWAYS, 0, 0xFF);
        GlStateManager._stencilMask(0xFF);
        GL11C.glDisable(GL11C.GL_STENCIL_TEST);
    }

    /** In a target of this size: only where the world drawn now shows. */
    private void cut(int width, int height) {
        WorldView.Part part = view.part(width, height);
        RenderSystem.enableScissor(part.x(), part.y(), part.width(), part.height());
    }

    /** Which pixels of the screen a pass is for, as {@link #onlyPixels} takes it. */
    private int pixelsFor(ScreenPass pass) {
        if (view.behindPortal()) {
            return GL11C.GL_EQUAL;
        }
        if (shown.isEmpty()) {
            return GL11C.GL_ALWAYS;
        }
        if (pass.portals) {
            return GL11C.GL_NOTEQUAL;
        }
        boolean lights = pass.pass.stage() == PackManifest.Stage.LIGHTING && !java.util.Collections.disjoint(pass.pass.outputs(), pictures);
        return lights || pass.pass.perWorld() ? GL11C.GL_EQUAL : GL11C.GL_ALWAYS;
    }

    private void run(PackManifest.Stage stage) {
        boolean any = false;
        String outerStage = StageProfiler.currentStage();
        for (ScreenPass pass : passes) {
            if (pass.pass.stage() != stage || pass.portals && (view.behindPortal() || shown.isEmpty())) {
                continue;
            }
            if (!any) {
                any = true;
                GL30C.glBindVertexArray(emptyVertexArray);
            }
            StageProfiler.stage((view.behindPortal() ? "portal pass " : "pass ") + pass.pass.name());
            draw(pass);
            if (pass.pass.perWorld() && !shown.isEmpty()) {
                for (WorldView world : shown) {
                    use(world);
                    draw(pass);
                }
                use(home);
            }
        }
        if (outerStage != null) {
            StageProfiler.stage(outerStage);
        }
    }

    private void draw(ScreenPass screenPass) {
        PackManifest.Pass pass = screenPass.pass;
        String first = pass.outputs().get(0);
        boolean screen = first.equals(PackManifest.SCREEN);
        int targetWidth = screen ? width : textures.width(first);
        int targetHeight = screen ? height : textures.height(first);
        boolean every = screen ? !pass.perWorld() : !textures.fullSize(first);
        int pixels = every ? GL11C.GL_ALWAYS : pixelsFor(screenPass);
        boolean masked = pixels != GL11C.GL_ALWAYS;
        // The marks come from the depth buffer that is not the world's own: that one the pass may read.
        int marks = !masked ? 0 : view.behindPortal() ? mainDepth : textures.farDepth();
        GlStateManager._glBindFramebuffer(GL30C.GL_FRAMEBUFFER,
                screen ? main.frameBufferId : textures.framebuffer(pass.outputs(), marks, masked, 0));
        GlStateManager._viewport(0, 0, targetWidth, targetHeight);
        boolean blend = pass.blend() == PackManifest.Blend.ADD;
        if (blend) {
            GlStateManager._enableBlend();
            GlStateManager._blendFuncSeparate(GL11C.GL_ONE, GL11C.GL_ONE, GL11C.GL_ONE, GL11C.GL_ONE);
        }
        if (masked) {
            onlyPixels(pixels);
        }
        boolean part = view.behindPortal() && !textures.table(first); // a table is needed whole
        if (part) {
            cut(targetWidth, targetHeight);
        }
        ProgramManager.glUseProgram(screenPass.program);
        boolean tiles = pass.stage() == PackManifest.Stage.SETUP;
        drawOver(targetWidth, targetHeight, tiles);
        for (int layer = 1; layer < textures.layers(first); layer++) {
            GlStateManager._glBindFramebuffer(GL30C.GL_FRAMEBUFFER, textures.framebuffer(pass.outputs(), 0, false, layer));
            GL20C.glUniform1i(screenPass.layerAt, layer);
            drawOver(targetWidth, targetHeight, tiles);
        }
        textures.makeMips(pass.outputs());
        if (part) {
            RenderSystem.disableScissor();
        }
        if (masked) {
            allPixels();
        }
        if (blend) {
            GlStateManager._disableBlend();
        }
    }

    private static final int TILE = 128;

    /**
     * Draws over the whole target. Tables made once may take a slow graphics card seconds, and Windows restarts a driver
     * that is busy with one thing for two: those are drawn in tiles, each finished before the next is started.
     */
    private static void drawOver(int width, int height, boolean tiles) {
        if (!tiles) {
            GL11C.glDrawArrays(GL11C.GL_TRIANGLES, 0, 3);
            return;
        }
        for (int y = 0; y < height; y += TILE) {
            for (int x = 0; x < width; x += TILE) {
                RenderSystem.enableScissor(x, y, Math.min(TILE, width - x), Math.min(TILE, height - y));
                GL11C.glDrawArrays(GL11C.GL_TRIANGLES, 0, 3);
                GL11C.glFinish();
            }
        }
        RenderSystem.disableScissor();
    }

    /** Self-test: per target, how many of its values are no numbers. */
    Map<String, Integer> invalidValues() {
        return textures.invalidValues();
    }

    boolean hasShadows() {
        return !pack.shadows().cascades().isEmpty();
    }

    /** What the shaders know about the player's world. */
    UniformValues homeValues() {
        return home.values;
    }

    boolean behindPortal() {
        return view.behindPortal();
    }

    int worldsBehindPortals() {
        return shown.size();
    }

    /** One line for F3 and the log. */
    String describe() {
        return pack.name() + ": " + passes.size() + " passes, " + (geometry.size() + terrain.size()) + " geometry programs, "
                + (textures.bytes() >> 20) + " MB targets, vertex " + TerrainFormat.stride(false) + " bytes"
                + (home == null || home.shadows == null ? "" : ", shadow maps drawn " + java.util.Arrays.toString(home.shadows.drawnMaps))
                + (shown.isEmpty() ? "" : ", " + shown.size() + " behind portals");
    }

    @Nullable
    int[] drawnShadowMaps() {
        return home == null || home.shadows == null ? null : home.shadows.drawnMaps.clone();
    }

    @Override
    public void close() {
        textures.close();
        forgetWorlds();
        GL20C.glDeleteProgram(startProgram);
        passes.forEach(pass -> GL20C.glDeleteProgram(pass.program));
        passes.clear();
        if (underWay != null) {
            ProgramWarmup.drop(List.of(underWay));
        }
        ready.values().forEach(GL20C::glDeleteProgram);
        geometry.values().forEach(GeometryShader::close);
        geometry.clear();
        routes.clear();
        terrain.values().forEach(TerrainShader::close);
        terrain.clear();
        GL30C.glDeleteVertexArrays(emptyVertexArray);
    }
}
