package com.NiceMan9018.AetherionCore.aetherion_core.shader;

import com.NiceMan9018.AetherionCore.aetherion_core.AetherionConfig;
import com.NiceMan9018.AetherionCore.aetherion_core.nativepack.NativePack;
import com.NiceMan9018.AetherionCore.aetherion_core.nativepack.NativePacks;
import com.NiceMan9018.AetherionCore.aetherion_core.nativepack.PackManifest;
import com.NiceMan9018.AetherionCore.aetherion_core.shader.pack.ConstOverrides;
import com.NiceMan9018.AetherionCore.aetherion_core.Aetherion_core;
import com.NiceMan9018.AetherionCore.aetherion_core.shader.pack.ProgramNames;
import com.NiceMan9018.AetherionCore.aetherion_core.shader.pack.PackEnvironment;
import com.NiceMan9018.AetherionCore.aetherion_core.shader.pack.PackOptions;
import com.NiceMan9018.AetherionCore.aetherion_core.shader.pack.ShaderPack;
import com.NiceMan9018.AetherionCore.aetherion_core.shader.pack.ShaderPackLoader;
import com.NiceMan9018.AetherionCore.aetherion_core.shader.pack.ShaderPackSource;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.logging.LogUtils;
import com.NiceMan9018.AetherionCore.aetherion_core.material.MaterialTable;
import com.NiceMan9018.AetherionCore.aetherion_core.material.PackIds;
import com.NiceMan9018.AetherionCore.aetherion_core.material.PackMaterials;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.function.Consumer;
import java.util.stream.Stream;
import javax.annotation.Nullable;
import com.NiceMan9018.AetherionCore.aetherion_core.shader.pack.ShaderOption;
import net.minecraft.SharedConstants;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.fml.loading.FMLPaths;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.event.TagsUpdatedEvent;
import org.lwjgl.opengl.GL11C;
import org.lwjgl.opengl.GL20C;
import org.slf4j.Logger;

/**
 * Owns the selected shader pack (Phase 4b). Packs live in {@code <game dir>/shaderpacks/}, as a
 * folder or a zip; chosen option values are kept in {@code shaderpacks/<pack>.txt}.
 * <p>
 * Phase 4b.1 loads and validates the pack only; nothing is drawn with it yet. Called on the render
 * thread; the loading itself runs in the background.
 */
@EventBusSubscriber(modid = Aetherion_core.MODID, value = Dist.CLIENT)
public final class ShaderPackManager {
    private static final Logger LOGGER = LogUtils.getLogger();

    @Nullable
    private static ShaderPack current;
    @Nullable
    private static PackEnvironment environment;
    private static boolean startupLoadDone;
    /** Bumped by every select/disable; a finished load only applies if it is still the latest. */
    private static int loadGeneration;

    private ShaderPackManager() {
    }

    public static Path directory() {
        return FMLPaths.GAMEDIR.get().resolve("shaderpacks");
    }

    @Nullable
    public static ShaderPack current() {
        return current;
    }

    /** The name of the pack that is on, whatever its format, as {@link #select} takes it; null for none. */
    @Nullable
    public static String currentName() {
        NativePack own = NativePacks.current();
        return current != null ? current.name() : own != null ? own.id() : null;
    }

    /** The self-tests' own packs, which they leave in the folder: nothing to offer the player. */
    private static final String SELF_TEST_PREFIX = "aetherion-selftest";
    private static final boolean SELF_TEST = Boolean.getBoolean("aetherion.selftest");

    /**
     * Pack names in the shaderpacks folder (created if missing). A pack in Aetherion's own format appears once per
     * mode, as {@code <file>#<mode>} ({@link #displayName}).
     */
    public static List<String> available() {
        Path dir = directory();
        List<String> out = new ArrayList<>();
        DISPLAY_NAMES.clear();
        try {
            Files.createDirectories(dir);
            try (Stream<Path> entries = Files.list(dir)) {
                entries.flatMap(p -> NativePack.isPack(p) ? NativePack.idsOf(p).stream()
                                : ShaderPackSource.looksLikePack(p) ? Stream.of(p.getFileName().toString()) : Stream.empty())
                        .filter(name -> SELF_TEST || !name.startsWith(SELF_TEST_PREFIX))
                        .sorted(String.CASE_INSENSITIVE_ORDER)
                        .forEach(out::add);
            }
        } catch (IOException e) {
            LOGGER.warn("Could not list {}", dir, e);
        }
        return out;
    }

    /**
     * Loads {@code name} (an entry of {@link #available()}) on a background thread and, once it has
     * loaded, makes it the current and configured pack on the render thread. A pack that fails to
     * load leaves the previous one in place. Loading big packs takes about a second, so it must not
     * run on the render thread.
     *
     * @param report receives one line on the render thread when done (success or the error)
     */
    public static CompletableFuture<ShaderPack> select(String name, Consumer<String> report) {
        Path path = directory().resolve(name).normalize();
        Path nativePath = nativePath(name);
        if (nativePath != null) {
            return selectNative(name, nativePath, report).thenApply(pack -> null);
        }
        if (!path.startsWith(directory()) || !ShaderPackSource.looksLikePack(path)) {
            report.accept("No shader pack called " + name + " in " + directory());
            return CompletableFuture.failedFuture(new IOException("No shader pack " + name));
        }
        PackEnvironment env = environment(); // GL strings: render thread
        Minecraft minecraft = Minecraft.getInstance();
        String language = minecraft.getLanguageManager().getSelected();
        int generation = ++loadGeneration;
        ConstOverrides overrides = new ConstOverrides(AetherionConfig.shadowResolution, AetherionConfig.shadowDistanceCap * 16.0F);
        return CompletableFuture.supplyAsync(() -> {
            try {
                long start = System.nanoTime();
                ShaderPack pack = ShaderPackLoader.load(path, env, PackOptions.load(optionsFile(name)), language, overrides);
                LOGGER.info("Loaded shader pack in {} ms: {}", (System.nanoTime() - start) / 1_000_000, pack.summary());
                for (String warning : pack.warnings()) {
                    LOGGER.warn("[{}] {}", name, warning);
                }
                return pack;
            } catch (IOException e) {
                throw new CompletionException(e);
            }
        }, Util.backgroundExecutor()).whenCompleteAsync((pack, error) -> {
            if (generation != loadGeneration) {
                return; // a newer select/disable superseded this load
            }
            if (error != null) {
                Throwable cause = error instanceof CompletionException && error.getCause() != null ? error.getCause() : error;
                LOGGER.error("Could not load shader pack {}", name, cause);
                report.accept("Could not load " + name + ": " + cause.getMessage());
                return;
            }
            setCurrent(pack, null);
            AetherionConfig.setShaderPack(name);
            report.accept("Loaded " + pack.name() + " (" + pack.options().all().size() + " options, "
                    + pack.warnings().size() + " warnings)");
        }, minecraft);
    }

    /** The file of a pack in Aetherion's own format, or null when {@code name} is none. */
    @Nullable
    private static Path nativePath(String name) {
        Path whole = directory().resolve(name).normalize(); // without a mode, or with the separator in the file's own name
        Path path = Files.exists(whole) ? whole : directory().resolve(NativePack.fileOf(name)).normalize();
        return path.startsWith(directory()) && NativePack.isPack(path) ? path : null;
    }

    /** What the player sees for a name of {@link #available()}. */
    public static String displayName(String name) {
        return DISPLAY_NAMES.computeIfAbsent(name, n -> {
            Path path = nativePath(n);
            return path != null ? NativePack.displayName(path, n) : n.replaceFirst("(?i)\\.zip$", "");
        });
    }

    /** Asked for every frame by the options screen; forgotten when the folder is looked at again. */
    private static final Map<String, String> DISPLAY_NAMES = new java.util.HashMap<>();

    private static CompletableFuture<NativePack> selectNative(String name, Path path, Consumer<String> report) {
        if (!NativePacks.supported()) {
            report.accept(displayName(name) + " needs OpenGL 3.3, which this graphics card or driver does not have");
            return CompletableFuture.failedFuture(new IOException("OpenGL 3.3 is missing"));
        }
        int generation = ++loadGeneration;
        return CompletableFuture.supplyAsync(() -> {
            try {
                return NativePack.load(path, name, PackOptions.load(optionsFile(name)));
            } catch (IOException e) {
                throw new CompletionException(e);
            }
        }, Util.backgroundExecutor()).whenCompleteAsync((pack, error) -> {
            if (generation != loadGeneration) {
                return;
            }
            if (error != null) {
                Throwable cause = error instanceof CompletionException && error.getCause() != null ? error.getCause() : error;
                if (PackManifest.NewerFormat.isCause(cause)) {
                    LOGGER.error("{} needs a newer version of Aetherion: {}", name, cause.getMessage());
                    net.minecraft.network.chat.Component message = net.minecraft.network.chat.Component.translatable(
                            "aetherion_core.toast.pack_newer", NativePack.fileOf(name).replaceFirst("(?i)\\.zip$", ""));
                    // Also when the game starts with it, where the report only goes to the log.
                    net.minecraft.client.gui.components.toasts.SystemToast.addOrUpdate(Minecraft.getInstance().getToasts(),
                            net.minecraft.client.gui.components.toasts.SystemToast.SystemToastId.PERIODIC_NOTIFICATION,
                            net.minecraft.network.chat.Component.translatable("aetherion_core.toast.pack_newer.title"), message);
                    report.accept(message.getString());
                    return;
                }
                LOGGER.error("Could not load shader pack {}", name, cause);
                report.accept("Could not load " + name + ": " + cause.getMessage());
                return;
            }
            pack.warnings().forEach(warning -> LOGGER.warn("[{}] {}", name, warning));
            setCurrent(null, pack);
            AetherionConfig.setShaderPack(name);
            report.accept("Loaded " + pack.name() + " (" + pack.manifest().options().size() + " options, " + pack.warnings().size() + " warnings)");
        }, Minecraft.getInstance());
    }

    /**
     * Phase 6.2: copies dropped packs ({@code .zip} files or folders with a {@code shaders} folder) into
     * the shaderpacks folder. Returns one line per path for the player (added, already there, not a pack).
     */
    public static List<String> addPacks(List<Path> paths) {
        List<String> report = new ArrayList<>();
        Path dir = directory();
        for (Path path : paths) {
            String name = path.getFileName() == null ? path.toString() : path.getFileName().toString();
            if (!ShaderPackSource.looksLikePack(path) && !NativePack.isPack(path)) {
                report.add(name + ": not a shader pack");
                continue;
            }
            Path target = dir.resolve(name).normalize();
            if (!target.startsWith(dir) || Files.exists(target)) {
                report.add(name + ": already in the shaderpacks folder");
                continue;
            }
            try {
                Files.createDirectories(dir);
                if (Files.isDirectory(path)) {
                    try (Stream<Path> files = Files.walk(path)) {
                        for (Path file : (Iterable<Path>) files::iterator) {
                            Path out = target.resolve(path.relativize(file).toString());
                            if (Files.isDirectory(file)) {
                                Files.createDirectories(out);
                            } else {
                                Files.copy(file, out);
                            }
                        }
                    }
                } else {
                    Files.copy(path, target);
                }
                report.add(name + ": added");
            } catch (IOException e) {
                LOGGER.warn("Could not copy {} into {}", path, dir, e);
                report.add(name + ": could not be copied (" + e.getMessage() + ")");
            }
        }
        return report;
    }

    /** Loads the configured pack again after the macros it sees changed (IP.6: another resource pack format). */
    public static void reloadForMacros() {
        String name = AetherionConfig.shaderPack;
        if (startupLoadDone && name != null && !name.isBlank()) {
            select(name, LOGGER::info);
        }
    }

    /** Turns shader packs off (also cancels a load in progress). */
    public static void disable() {
        loadGeneration++;
        setCurrent(null, null);
        AetherionConfig.setShaderPack("");
    }

    /**
     * Swaps the current pack. When the old or the new one draws the world's geometry, the chunks are
     * rebuilt: meshes then carry the extended vertex and the new pack's block ids (4b.5b), or go back
     * to the compact vertex.
     */
    private static void setCurrent(@Nullable ShaderPack pack, @Nullable NativePack nativePack) {
        boolean before = routesGeometry() || NativePacks.current() != null;
        boolean change = (current != pack || NativePacks.current() != nativePack) && !NativePacks.sameMeshes(nativePack);
        current = pack;
        NativePacks.select(nativePack);
        ID_TABLES.clear();
        Minecraft minecraft = Minecraft.getInstance();
        if (change && (before || routesGeometry() || nativePack != null) && minecraft.level != null) {
            minecraft.levelRenderer.allChanged();
        }
    }

    /** Whether the current pack draws the current world's geometry with its gbuffers programs. */
    public static boolean routesGeometry() {
        Minecraft minecraft = Minecraft.getInstance();
        return minecraft.level != null && routesGeometry(minecraft.level.dimension().location().toString());
    }

    private static boolean routesGeometry(String dimension) {
        ShaderPack pack = current;
        return pack != null && pack.programsFor(dimension).programs().keySet().stream().anyMatch(ProgramNames::isGbuffers);
    }

    /**
     * Installs the {@link MaterialTable} for meshing {@code level} (the pack's {@code block.properties}
     * ids and {@code layer.*} overrides while it draws the level's geometry, else all 0) and the
     * entity/item ids of {@link PackIds}. Called whenever the player's world's chunks are rebuilt.
     * Returns whether the pack draws the geometry (meshes then use the extended vertex).
     */
    public static boolean drawsGeometry(net.minecraft.client.multiplayer.ClientLevel level) {
        return current != null && routesGeometry(level.dimension().location().toString());
    }

    private record IdTables(PackMaterials.Result blocks, PackMaterials.OtherIds others) {
        static IdTables of(ShaderPack.PackIds ids) {
            return new IdTables(PackMaterials.build(ids.blocks()), PackMaterials.buildOthers(ids.items(), ids.entities()));
        }
    }

    /** Per id files of the current pack: working them out takes up to 70 ms, too long for a walk through a portal. */
    private static final Map<ShaderPack.PackIds, CompletableFuture<IdTables>> ID_TABLES = new java.util.IdentityHashMap<>();

    private static IdTables idTables(ShaderPack.PackIds ids) {
        CompletableFuture<IdTables> known = ID_TABLES.get(ids);
        if (known == null || known.isCompletedExceptionally()) {
            known = CompletableFuture.completedFuture(IdTables.of(ids));
            ID_TABLES.put(ids, known);
        }
        return known.join();
    }

    /** The player may soon be in this dimension: its ids are worked out in the background. */
    public static void prepareMaterials(String dimension) {
        if (current != null) {
            ID_TABLES.computeIfAbsent(current.idsFor(dimension), ids -> CompletableFuture.supplyAsync(() -> IdTables.of(ids), Util.backgroundExecutor()));
        }
    }

    public static boolean installMaterials(net.minecraft.client.multiplayer.ClientLevel level) {
        String dimension = level.dimension().location().toString();
        ShaderPack pack = current;
        if (pack == null || !routesGeometry(dimension)) {
            PackIds.install(new int[0], new int[0], -1);
            if (!NativePacks.installMaterials()) {
                MaterialTable.install(new int[0]);
                TerrainLighting.reset();
            }
            return false;
        }
        installLighting(pack, dimension);
        ShaderPack.PackIds ids = pack.idsFor(dimension);
        IdTables tables = idTables(ids);
        PackMaterials.Result result = tables.blocks();
        MaterialTable.install(result.table(), result.layers());
        PackMaterials.OtherIds others = tables.others();
        PackIds.install(others.items(), others.entityTypes(), others.currentPlayer());
        LOGGER.info("{}: block ids for {} block states ({} names not in this game), {} item and {} entity entries",
                pack.name(), result.mappedStates(), result.unknownNames() + others.unknownNames(),
                ids.items().entries().size(), ids.entities().entries().size());
        return true;
    }

    /**
     * Resolves the pack's block tags again after the server sent its tags ({@code /reload}, a data
     * pack switched on). Rebuilds the chunks if a block's id changed; returns whether it did.
     */
    public static boolean refreshBlockTags() {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.level != null && NativePacks.materialsChanged()) {
            LOGGER.info("{}: block tags changed, rebuilding chunks", currentName());
            minecraft.levelRenderer.allChanged();
            return true;
        }
        ShaderPack pack = current;
        if (pack == null || !routesGeometry()) {
            return false;
        }
        var blocks = pack.idsFor(minecraft.level.dimension().location().toString()).blocks();
        if (blocks.tags().isEmpty() || MaterialTable.hasIds(PackMaterials.build(blocks).table())) {
            return false;
        }
        LOGGER.info("{}: block tags changed, rebuilding chunks", pack.name());
        minecraft.levelRenderer.allChanged();
        return true;
    }

    @SubscribeEvent
    static void onLeave(net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent.LoggingOut event) {
        com.NiceMan9018.AetherionCore.aetherion_core.shader.pipeline.PackPipelines.forgetFailure();
        NativePacks.leaveWorld();
    }

    private static void forgetIds() {
        ID_TABLES.clear();
        NativePacks.forgetMaterials();
    }

    /** Fired on the render thread, after the block registry has the new tags. */
    @SubscribeEvent
    static void onTagsUpdated(TagsUpdatedEvent event) {
        if (RenderSystem.isOnRenderThread()) { // also the integrated server's, whose tags are the client's
            forgetIds();
        } else {
            Minecraft.getInstance().execute(ShaderPackManager::forgetIds);
        }
        if (event.getUpdateCause() == TagsUpdatedEvent.UpdateCause.CLIENT_PACKET_RECEIVED) {
            refreshBlockTags();
        }
    }

    /** IP.2: the pack's {@code oldLighting}, {@code separateAo} and {@code ambientOcclusionLevel}. */
    private static void installLighting(ShaderPack pack, String dimension) {
        float level = 1.0F;
        for (var source : pack.programsFor(dimension).programs().values()) {
            var c = source.directives().consts().get("ambientOcclusionLevel");
            if (c != null) {
                try {
                    level = Float.parseFloat(c.value().replaceAll("[fF]$", ""));
                    break;
                } catch (NumberFormatException ignored) {
                    // an expression: keep looking, else the default
                }
            }
        }
        boolean oldLighting = pack.properties().getBoolean("oldLighting", false);
        boolean separateAo = pack.properties().getBoolean("separateAo", false);
        TerrainLighting.set(oldLighting, level, separateAo);
        LOGGER.info("{}: block lighting: oldLighting {}, separateAo {}, ambientOcclusionLevel {}", pack.name(),
                oldLighting, separateAo, TerrainLighting.ambientOcclusionLevel());
    }

    /** Sets an option of the current pack, saves it and reloads the pack. */
    public static void setOption(String option, String value, Consumer<String> report) throws IOException {
        ShaderPack pack = current;
        if (pack == null) {
            throw new IOException("No shader pack loaded");
        }
        ShaderOption definition = pack.options().get(option);
        if (definition == null || !definition.accepts(value)) {
            throw new IOException("Option " + option + " does not accept " + value);
        }
        Map<String, String> saved = new java.util.TreeMap<>(PackOptions.load(optionsFile(pack.name())));
        if (value.equals(definition.defaultValue())) {
            saved.remove(option);
        } else {
            saved.put(option, value);
        }
        PackOptions.write(optionsFile(pack.name()), saved);
        select(pack.name(), report);
    }

    /**
     * Phase 6.1: replaces the current pack's saved option values (name → value; defaults are dropped,
     * unknown names and values refused), writes {@code <pack>.txt} and reloads the pack.
     */
    public static void setOptions(Map<String, String> values, Consumer<String> report) throws IOException {
        ShaderPack pack = current;
        if (pack == null) {
            throw new IOException("No shader pack loaded");
        }
        Map<String, String> saved = new java.util.TreeMap<>();
        for (Map.Entry<String, String> entry : values.entrySet()) {
            ShaderOption definition = pack.options().get(entry.getKey());
            if (definition == null || !definition.accepts(entry.getValue())) {
                throw new IOException("Option " + entry.getKey() + " does not accept " + entry.getValue());
            }
            if (!entry.getValue().equals(definition.defaultValue())) {
                saved.put(entry.getKey(), entry.getValue());
            }
        }
        PackOptions.write(optionsFile(pack.name()), saved);
        select(pack.name(), report);
    }

    /**
     * The same for the current pack in Aetherion's own format. Each of its modes has values of its own; what a mode
     * has anyway is not written down.
     */
    public static void setNativeOptions(Map<String, String> values, Consumer<String> report) throws IOException {
        NativePack pack = NativePacks.current();
        if (pack == null) {
            throw new IOException("No shader pack loaded");
        }
        Map<String, String> saved = new java.util.TreeMap<>();
        for (var option : pack.manifest().options()) {
            String value = values.getOrDefault(option.name(), pack.defaultOf(option));
            if (!option.values().contains(value)) {
                throw new IOException("Option " + option.name() + " does not accept " + value);
            }
            if (!value.equals(pack.defaultOf(option))) {
                saved.put(option.name(), value);
            }
        }
        PackOptions.write(optionsFile(pack.id()), saved);
        select(pack.id(), report);
    }

    private static Path optionsFile(String packName) {
        return directory().resolve(packName + ".txt");
    }

    /**
     * Standard macros for this machine (needs the GL context, so computed on the render thread),
     * with Iris's when {@link AetherionConfig#reportAsIris} is on.
     */
    public static PackEnvironment environment() {
        return environment(AetherionConfig.reportAsIris);
    }

    /** {@link #environment()} with or without Iris's macros, whatever the setting. */
    public static PackEnvironment environment(boolean iris) {
        PackEnvironment base = baseEnvironment();
        if (com.NiceMan9018.AetherionCore.aetherion_core.shader.pipeline.PackPipelines.customImagesActive()) {
            base = base.withCustomImages();
        }
        if (com.NiceMan9018.AetherionCore.aetherion_core.shader.pipeline.PackPipelines.storageBuffersActive()) {
            base = base.withStorageBuffers();
        }
        if (org.lwjgl.opengl.GL.getCapabilities().OpenGL43) {
            base = base.withFeature("COMPUTE_SHADERS"); // setup/begin/prepare/deferred/composite .csh run
        }
        var format = com.NiceMan9018.AetherionCore.aetherion_core.shader.pbr.PbrTextures.format();
        if (format != null) {
            base = base.withMacros(format.macros());
        }
        if (com.NiceMan9018.AetherionCore.aetherion_core.compat.dh.DhCompat.rendering()) {
            base = base.withDistantHorizons();
        }
        return iris ? base.withIris() : base;
    }

    private static PackEnvironment baseEnvironment() {
        if (environment == null) {
            environment = PackEnvironment.standard(mcVersion(), glVersion(GL11C.glGetString(GL11C.GL_VERSION)),
                    glVersion(GL11C.glGetString(GL20C.GL_SHADING_LANGUAGE_VERSION)), System.getProperty("os.name", ""),
                    String.valueOf(GL11C.glGetString(GL11C.GL_VENDOR)),
                    String.valueOf(GL11C.glGetString(GL11C.GL_RENDERER))).withExtensions(glExtensions());
        }
        return environment;
    }

    /** The context's GL extension names ({@code GL_NUM_EXTENSIONS} / {@code glGetStringi}). */
    private static List<String> glExtensions() {
        int count = GL11C.glGetInteger(org.lwjgl.opengl.GL30C.GL_NUM_EXTENSIONS);
        List<String> names = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            String name = org.lwjgl.opengl.GL30C.glGetStringi(GL11C.GL_EXTENSIONS, i);
            if (name != null) {
                names.add(name);
            }
        }
        return names;
    }

    /** "1.21.1" → 12101. */
    static int mcVersion() {
        String[] parts = SharedConstants.getCurrentVersion().getName().split("\\.");
        int major = parts.length > 0 ? parse(parts[0]) : 1;
        int minor = parts.length > 1 ? parse(parts[1]) : 0;
        int patch = parts.length > 2 ? parse(parts[2]) : 0;
        return major * 10000 + minor * 100 + patch;
    }

    /** "4.60 NVIDIA" → 460, "3.3.0 Mesa" → 330. */
    static int glVersion(@Nullable String text) {
        if (text == null) {
            return 330;
        }
        String number = text.strip().split("\\s+")[0];
        String[] parts = number.split("\\.");
        int major = parse(parts[0]);
        int minor = parts.length > 1 ? parse(parts[1].substring(0, 1)) : 0;
        return major * 100 + minor * 10;
    }

    private static int parse(String text) {
        try {
            return Integer.parseInt(text.replaceAll("\\D.*", ""));
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    /** Loads the configured pack once the game is up (first client tick, on the render thread). */
    @SubscribeEvent
    static void onClientTick(ClientTickEvent.Post event) {
        if (startupLoadDone) {
            return;
        }
        startupLoadDone = true;
        String name = AetherionConfig.shaderPack;
        if (name == null || name.isBlank()) {
            return;
        }
        select(name, LOGGER::info);
    }
}
