package com.NiceMan9018.AetherionCore.aetherion_core.debug;

import net.minecraft.world.level.block.StandingSignBlock;
import net.minecraft.world.level.block.entity.SignBlockEntity;
import net.minecraft.world.level.block.entity.SignText;
import net.minecraft.world.level.block.state.properties.RotationSegment;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.network.chat.Component;
import com.NiceMan9018.AetherionCore.aetherion_core.shader.PackDrawSettings;
import com.NiceMan9018.AetherionCore.aetherion_core.shader.pipeline.Horizon;
import com.NiceMan9018.AetherionCore.aetherion_core.shader.pack.PackMenu;
import com.NiceMan9018.AetherionCore.aetherion_core.client.gui.options.AetherionOptionsScreen;
import com.NiceMan9018.AetherionCore.aetherion_core.Aetherion_core;
import com.NiceMan9018.AetherionCore.aetherion_core.AetherionConfig;
import com.NiceMan9018.AetherionCore.aetherion_core.core.GlCapabilities;
import com.NiceMan9018.AetherionCore.aetherion_core.shader.pbr.PbrTextures;
import net.minecraft.resources.ResourceLocation;
import java.util.Arrays;
import com.NiceMan9018.AetherionCore.aetherion_core.chunk.TerrainRenderer;
import com.NiceMan9018.AetherionCore.aetherion_core.portal.PortalRenderer;
import com.NiceMan9018.AetherionCore.aetherion_core.portal.SecondaryWorldRenderer;
import com.NiceMan9018.AetherionCore.aetherion_core.shader.ShaderPackManager;
import com.NiceMan9018.AetherionCore.aetherion_core.shader.pack.ShaderPack;
import com.NiceMan9018.AetherionCore.aetherion_core.shader.pack.ShaderPackLoader;
import com.NiceMan9018.AetherionCore.aetherion_core.shader.pack.ShaderPackSource;
import com.NiceMan9018.AetherionCore.aetherion_core.shader.pipeline.PackCompileTest;
import com.NiceMan9018.AetherionCore.aetherion_core.shader.pipeline.PackPipelines;
import com.NiceMan9018.AetherionCore.aetherion_core.shader.uniform.UniformValues;
import com.NiceMan9018.AetherionCore.aetherion_core.world.RenderWorldContext;
import com.NiceMan9018.AetherionCore.aetherion_core.world.WorldContextManager;
import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.logging.LogUtils;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Locale;
import java.util.function.BiConsumer;
import javax.annotation.Nullable;
import net.minecraft.client.CloudStatus;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.animal.Pig;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.GameRules;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;

/**
 * Phase 4b.2 part of the self-test. Installs a small core-profile pack (shipped in the mod's
 * resources) and, with a portal open in front of a pinned camera, checks:
 * <ul>
 *   <li>its four programs compile and run with no GL errors;</li>
 *   <li>{@code composite} inverts the scene: outside the portal, the frame is 255 minus the frame
 *       without the pack (targets, colortex0 input, write side, flip, final to screen);</li>
 *   <li>the dimension flag marks the portal: {@code composite1} turns it into colortex3 and
 *       {@code final} paints it red;</li>
 *   <li>turning the pack off gives back the original frame.</li>
 * </ul>
 */
final class PackSelfTest {
    private static final Logger LOGGER = LogUtils.getLogger();
    static final String PACK_NAME = "aetherion-selftest";
    private static final String RESOURCE_ROOT = "/assets/" + Aetherion_core.MODID + "/selftest/pack/shaders/";
    private static final List<String> FILES = List.of("lib/quad.glsl", "deferred.vsh", "deferred.fsh",
            "composite.vsh", "composite.fsh", "composite1.vsh", "composite1.fsh", "composite2.vsh", "composite2.fsh", "final.vsh", "final.fsh", "lang/en_US.lang",
            "shaders.properties");
    /** Second pack (4b.5): gbuffers programs only, each writing (renderStage, marker) to colortex5. */
    static final String GBUFFERS_PACK_NAME = "aetherion-selftest-gbuffers";
    /** Custom images and compute programs (CI.2): each stage leaves a number in an image the test reads back. */
    static final String IMAGES_PACK_NAME = "aetherion-selftest-images";
    private static final String IMAGES_ROOT = "/assets/" + Aetherion_core.MODID + "/selftest/images/shaders/";
    private static final List<String> IMAGES_FILES = List.of("shaders.properties", "setup.csh", "shadow.vsh", "shadow.fsh",
            "shadowcomp.csh", "composite.csh", "gbuffers_terrain.vsh", "gbuffers_terrain.fsh", "composite1.vsh", "composite1.fsh",
            "data/start.bin");
    private static final String GBUFFERS_ROOT = "/assets/" + Aetherion_core.MODID + "/selftest/gbuffers/shaders/";
    private static final List<String> GBUFFERS_FILES = List.of("gbuffers_basic.vsh", "gbuffers_basic.fsh",
            "gbuffers_entities.vsh", "gbuffers_entities.fsh", "gbuffers_skybasic.vsh", "gbuffers_skybasic.fsh",
            "gbuffers_terrain.vsh", "gbuffers_terrain.fsh", "gbuffers_textured.vsh", "gbuffers_textured.fsh",
            "block.properties", "entity.properties", "item.properties", "gbuffers_block.vsh", "gbuffers_block.fsh",
            "shaders.properties", "shadow.vsh", "shadow.fsh", "shadow_block.vsh", "shadow_block.fsh",
            "shadow_water.vsh", "shadow_water.fsh", "composite.vsh", "composite.fsh",
            "gbuffers_hand.vsh", "gbuffers_hand.fsh", "composite1.vsh", "composite1.fsh");
    /** Ticks for vanilla (or Aetherion) to rebuild the chunks after the pack switches terrain renderers. */
    private static final int REBUILD_TICKS = 100;
    private static final int RADIUS = 4;
    private static final int TIMEOUT_TICKS = 1200;

    private boolean savedShadowEntities;
    @Nullable
    private ShaderPack packBeforeReload;
    @Nullable
    private AetherionOptionsScreen realSettings;

    private boolean reloadSeen;

    /**
     * 6.3: {@code scale.composite1 = 0.5 0.25 0.25} — colortex13 is 1 exactly in the viewport
     * (0.25 w, 0.25 h, 0.5 w, 0.5 h) and 0 everywhere else.
     */
    /**
     * 7.2: {@code centerDepth} comes from the one-pixel copy pass without a stall and matches
     * depthtex0 at the centre (colortex10.r, written by the gbuffers test pack's composite; the
     * camera is still, so the frames agree); the main framebuffer is bound again after the frame.
     */
    private void verifyCenterDepthAndBinding(Minecraft minecraft) {
        PackPipelines.TargetImage depths = PackPipelines.readTarget(10);
        float center = PackPipelines.values().centerDepth;
        float expected = depths == null ? Float.NaN
                : depths.data()[((depths.height() / 2) * depths.width() + depths.width() / 2) * 4];
        check.accept(String.format(Locale.ROOT, "centerDepth from the copy pass matches depthtex0 at the centre (%.6f vs %.6f)",
                center, expected), depths != null && expected < 1.0F && Math.abs(center - expected) < 1.0e-5F);
        int bound = org.lwjgl.opengl.GL11C.glGetInteger(org.lwjgl.opengl.GL30C.GL_DRAW_FRAMEBUFFER_BINDING);
        check.accept("framebuffers: pack draws keep their framebuffer bound, and the main one is bound again by the end of the frame ("
                        + bound + " vs main " + minecraft.getMainRenderTarget().frameBufferId + ")",
                bound == minecraft.getMainRenderTarget().frameBufferId
                        && !com.NiceMan9018.AetherionCore.aetherion_core.shader.pipeline.FramebufferBinding.mainPending());
    }

    private void verifyScaledPass() {
        PackPipelines.TargetImage image = PackPipelines.readTarget(13);
        if (image == null) {
            check.accept("scale: colortex13 read back", false);
            return;
        }
        int w = image.width();
        int h = image.height();
        int x0 = (int) (w * 0.25F);
        int y0 = (int) (h * 0.25F);
        int x1 = x0 + Math.max(1, (int) (w * 0.5F));
        int y1 = y0 + Math.max(1, (int) (h * 0.5F));
        int insideMarked = 0;
        int inside = 0;
        int outsideMarked = 0;
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                boolean marked = image.data()[(y * w + x) * 4] == 1.0F;
                if (x >= x0 && x < x1 && y >= y0 && y < y1) {
                    inside++;
                    insideMarked += marked ? 1 : 0;
                } else {
                    outsideMarked += marked ? 1 : 0;
                }
            }
        }
        check.accept(String.format(Locale.ROOT, "scale: composite1 at scale 0.5, offset 0.25 0.25 draws exactly its viewport"
                        + " (%d of %d pixels inside, %d outside; target %dx%d)", insideMarked, inside, outsideMarked, w, h),
                inside > 0 && insideMarked == inside && outsideMarked == 0);
    }
    /** A screen the test keeps open across ticks (6.2); null otherwise. */
    @Nullable
    private AetherionOptionsScreen keepScreen;
    private static final String COPY_NAME = PACK_NAME + "-copy";
    private static final String DROP_NAME = PACK_NAME + "-dropped.zip";

    /** 6.2: Video Settings stays open with Off pending while a pack is copied into the folder. */
    private void beginListRefresh(Minecraft minecraft) {
        removeListRefreshCopies(minecraft);
        keepScreen = new AetherionOptionsScreen(null);
        minecraft.setScreen(keepScreen);
        boolean clicked = keepScreen.clickOption("shader_pack_off");
        try {
            copyTree(ShaderPackManager.directory().resolve(PACK_NAME), ShaderPackManager.directory().resolve(COPY_NAME));
        } catch (IOException e) {
            LOGGER.warn("[Aetherion self-test] copy", e);
        }
        if (!clicked) {
            check.accept("Shader Packs: Off row clicked", false);
        }
        next(Step.LIST_REFRESH);
    }

    private void endListRefresh(Minecraft minecraft) {
        removeListRefreshCopies(minecraft);
        turnPackOffThroughMenu(minecraft);
    }

    private static void removeListRefreshCopies(Minecraft minecraft) {
        try {
            deleteTree(ShaderPackManager.directory().resolve(COPY_NAME));
            Files.deleteIfExists(ShaderPackManager.directory().resolve(DROP_NAME));
            deleteTree(minecraft.gameDirectory.toPath().resolve("selftest-drop"));
        } catch (IOException e) {
            LOGGER.warn("[Aetherion self-test] could not remove the copied packs", e);
        }
    }

    /** The installed test pack as a .zip outside the shaderpacks folder (to drop on the window). */
    private static Path zipTestPack(Minecraft minecraft) throws IOException {
        Path source = ShaderPackManager.directory().resolve(PACK_NAME);
        Path zip = minecraft.gameDirectory.toPath().resolve("selftest-drop").resolve(DROP_NAME);
        Files.createDirectories(zip.getParent());
        try (java.util.zip.ZipOutputStream out = new java.util.zip.ZipOutputStream(Files.newOutputStream(zip));
             java.util.stream.Stream<Path> files = Files.walk(source)) {
            for (Path file : (Iterable<Path>) files::iterator) {
                if (Files.isRegularFile(file)) {
                    out.putNextEntry(new java.util.zip.ZipEntry(source.relativize(file).toString().replace('\\', '/')));
                    out.write(Files.readAllBytes(file));
                    out.closeEntry();
                }
            }
        }
        return zip;
    }

    private static void copyTree(Path from, Path to) throws IOException {
        try (java.util.stream.Stream<Path> files = Files.walk(from)) {
            for (Path file : (Iterable<Path>) files::iterator) {
                Path out = to.resolve(from.relativize(file).toString());
                if (Files.isDirectory(file)) {
                    Files.createDirectories(out);
                } else {
                    Files.copy(file, out, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                }
            }
        }
    }

    private static void deleteTree(Path root) throws IOException {
        if (!Files.exists(root)) {
            return;
        }
        try (java.util.stream.Stream<Path> files = Files.walk(root)) {
            for (Path file : files.sorted(java.util.Comparator.reverseOrder()).toList()) {
                Files.delete(file);
            }
        }
    }

    private void expectReload() {
        packBeforeReload = ShaderPackManager.current();
        reloadSeen = false;
    }

    /** Off through the menu (5.3), then on to the next stage; the test pack's saved options are removed. */
    private void turnPackOffThroughMenu(Minecraft minecraft) {
        try {
            Files.deleteIfExists(ShaderPackManager.directory().resolve(PACK_NAME + ".txt"));
        } catch (IOException e) {
            LOGGER.warn("[Aetherion self-test] could not delete the test pack's options", e);
        }
        check.accept("menu: Off and Done turns the pack off", chooseInMenu(minecraft, "shader_pack_off")
                && ShaderPackManager.current() == null && AetherionConfig.shaderPack.isEmpty());
        next(Step.PACK_OFF);
    }

    /** Video Settings, then "Shader pack settings > Open": the pack settings screen, or null. */
    @Nullable
    static AetherionOptionsScreen openPackSettings(Minecraft minecraft) {
        AetherionOptionsScreen video = new AetherionOptionsScreen(null);
        minecraft.setScreen(video);
        if (!video.clickOption("pack_settings")) {
            return null;
        }
        return minecraft.screen instanceof AetherionOptionsScreen opened && opened != video ? opened : null;
    }

    /** Clicks Yes on the confirmation screen that is open. */
    private static boolean pressYes(Minecraft minecraft) {
        if (!(minecraft.screen instanceof net.minecraft.client.gui.screens.ConfirmScreen confirm)) {
            return false;
        }
        for (net.minecraft.client.gui.components.events.GuiEventListener child : confirm.children()) {
            if (child instanceof net.minecraft.client.gui.components.Button button
                    && button.getMessage().equals(net.minecraft.network.chat.CommonComponents.GUI_YES)) {
                button.onPress();
                return true;
            }
        }
        return false;
    }

    private static String savedOptionsText() {
        try {
            Path file = ShaderPackManager.directory().resolve(PACK_NAME + ".txt");
            return Files.isRegularFile(file) ? Files.readString(file) : "";
        } catch (IOException e) {
            return "(" + e + ")";
        }
    }

    /** RGB of a pixel inside the 8x8 bottom-left corner of the last frame. */
    private static int cornerPixel(Minecraft minecraft) {
        NativeImage image = Screenshot.takeScreenshot(minecraft.getMainRenderTarget());
        int abgr = image.getPixelRGBA(3, image.getHeight() - 4);
        image.close();
        return (abgr & 0xFF) << 16 | (abgr >> 8 & 0xFF) << 8 | (abgr >> 16 & 0xFF);
    }

    /**
     * shadowEntities=true: the pig (in front of the camera, so inside the shadow camera's view) is in the
     * shadow map with its entityId; entities the shadow camera cannot see are not drawn (5.3).
     */
    private void verifyShadowEntities(Minecraft minecraft) {
        PackPipelines.TargetImage colors = PackPipelines.readShadow(0);
        if (colors == null) {
            check.accept("shadowEntities: shadowcolor0 read back", false);
            return;
        }
        int pig = 0;
        for (int i = 0; i < colors.data().length; i += 4) {
            if (colors.data()[i + 1] == 7.0F && colors.data()[i + 2] == 50001.0F) {
                pig++;
            }
        }
        int drawn = PackPipelines.shadowStats()[2];
        int all = 0;
        for (net.minecraft.world.entity.Entity ignored : minecraft.level.entitiesForRendering()) {
            all++;
        }
        check.accept(String.format(Locale.ROOT, "shadowEntities: the pig is in the shadow map with entityId 50001 (%d texels;"
                + " %d of the level's %d entities drawn into it)", pig, drawn, all), pig > 10 && drawn >= 2 && drawn <= all);
    }

    /** Opens Video Settings and checks the options are there (radio rows are clicked, nothing applied). */
    private static boolean menuHas(Minecraft minecraft, String... ids) {
        AetherionOptionsScreen screen = new AetherionOptionsScreen(null);
        minecraft.setScreen(screen);
        boolean found = true;
        for (String id : ids) {
            if (!id.equals("open_pack_folder")) { // clicking it would open the folder on the desktop
                found &= screen.clickOption(id);
            } else {
                found &= screen.hasOption(id);
            }
        }
        minecraft.setScreen(null); // closed without Done: the clicks stay pending and are dropped
        return found;
    }

    /** Opens Video Settings (Aetherion's screen), clicks option {@code id}, then Done. Returns whether it was there. */
    static boolean chooseInMenu(Minecraft minecraft, String id) {
        AetherionOptionsScreen screen = new AetherionOptionsScreen(null);
        minecraft.setScreen(screen);
        boolean found = screen.clickOption(id);
        screen.clickDone();
        if (minecraft.screen != null) {
            minecraft.setScreen(null);
        }
        return found;
    }

    private int visibleBeforeFog;
    private int fogQuiet;
    /** The tick at which the fog check began, or -1 while the view settles. */
    private int fogStart = -1;

    private enum Step { SETUP, WAIT_MESH, BASELINE, WAIT_PACK, VERIFY, OPT_MARK, OPT_PROFILE, OPT_RESET, LIST_REFRESH, RELOAD_WAIT, PACK_OFF, GB_WAIT, GB_VERIFY, GB_HAND, GB_GLINT, GB_SHADOW_ENTITIES, GB_BOB, GB_STARS, GB_LIMITS, GB_LIMITS_BACK, GB_FOG, GB_PBR, GB_SCALE, GB_ALPHA, GB_COMPAT, CI_WAIT, CI_VERIFY, SB_RELOAD_WAIT, SB_BUDGET_WAIT, SB_OFF_WAIT, CI_OFF_WAIT, GB_OFF, REAL_WAIT, REAL_SHADOW_CULL, REAL_IRIS, REAL_WSR, REAL_SETTINGS, REAL_SETTINGS_SUB, DONE }

    private final BiConsumer<String, Boolean> check;
    /** CI.2: the pack that was current before a select, so a wait can tell when the new load is in (loads are async). */
    @Nullable
    private Object packBeforeSelect;
    private boolean newPackSeen;
    private final ResourceKey<Level> target;
    private Step step = Step.SETUP;
    private int ticks;
    private int idleTicks;
    private int framesAtLoad;
    @Nullable
    private NativeImage baseline;
    private boolean savedHideGui;
    private boolean savedPause;
    @Nullable
    private CloudStatus savedClouds;
    private Vec3 pinnedPos;
    private float pinnedYaw;
    /** Server-side test props of the gbuffers stage (4b.5c); removed before the frame comparison. */
    private final List<Entity> props = java.util.Collections.synchronizedList(new java.util.ArrayList<>());
    @Nullable
    private volatile BlockPos chestPos;
    @Nullable
    private volatile BlockState chestReplaced;
    /** 4b.6b: stained glass of the player's world between the camera and the portal. */
    @Nullable
    private volatile BlockPos glassPos;
    @Nullable
    private volatile BlockState glassReplaced;
    /** IP.1: an unlisted light block (glowstone) on the chest. */
    private volatile BlockPos lightPos;
    private volatile BlockState lightReplaced;
    private volatile long savedDayTime = -1L;
    /** 2026-12-17: geometry memory and live arenas before any pack, to compare after a pack on/off. */
    private long baseGeometry = -1L;
    /** The baseline was taken after the player's terrain had been settled for 20 ticks (as the after value). */
    private boolean baselineSettled;
    private int baseArenas;
    private long baseLiveBytes;
    private long packGeometry = -1L;
    /** Share of the vertices in sections the visibility search does not reach. */
    private double baseUnreachable;
    private double packUnreachable;
    private volatile boolean savedDaylightCycle = true;

    PackSelfTest(BiConsumer<String, Boolean> check, ResourceKey<Level> target) {
        this.check = check;
        this.target = target;
    }

    boolean tick(Minecraft minecraft) {
        if (minecraft.player == null || minecraft.level == null) {
            check.accept("pack: world still loaded", false);
            return true;
        }
        if (minecraft.screen != null && minecraft.screen != realSettings && minecraft.screen != keepScreen) { // 6.1: the pack settings screenshots keep theirs
            minecraft.setScreen(null);
        }
        pin(minecraft);
        ticks++;
        switch (step) {
            case SETUP -> {
                savedHideGui = minecraft.options.hideGui;
                savedPause = minecraft.options.pauseOnLostFocus;
                minecraft.options.hideGui = true;
                minecraft.options.pauseOnLostFocus = false;
                pinnedPos = minecraft.player.position();
                pinnedYaw = minecraft.player.getYRot();
                pin(minecraft);
                pinTime(minecraft);
                try {
                    install();
                    Files.deleteIfExists(ShaderPackManager.directory().resolve(PACK_NAME + ".txt")); // a stale run's options
                } catch (IOException e) {
                    check.accept("pack: self-test pack installed (" + e + ")", false);
                    restore(minecraft);
                    return true;
                }
                DebugViewports.open(target, RADIUS);
                next(Step.WAIT_MESH);
            }
            case WAIT_MESH -> {
                RenderWorldContext context = context();
                SecondaryWorldRenderer world = context == null ? null : context.portalRenderer();
                TerrainRenderer terrain = world == null ? null : world.terrain();
                boolean idle = terrain != null && terrain.stats.visible > 0 && terrain.unbuiltVisible() == 0
                        && settled(TerrainRenderer.primary());
                idleTicks = idle ? idleTicks + 1 : 0;
                if ((ticks >= 60 && idleTicks >= 20) || ticks > TIMEOUT_TICKS) {
                    baselineSettled = idleTicks >= 20;
                    next(Step.BASELINE);
                }
            }
            case BASELINE -> {
                if (ticks == 2) {
                    baseline = Screenshot.takeScreenshot(minecraft.getMainRenderTarget());
                    framesAtLoad = PackPipelines.framesRun;
                    TerrainRenderer primary = TerrainRenderer.primary();
                    if (primary != null && settled(primary)) {
                        baseGeometry = primary.arenaUsedBytes();
                        baseUnreachable = primary.unreachableShare();
                        baseArenas = com.NiceMan9018.AetherionCore.aetherion_core.gpu.buffer.DeviceArena.liveArenas();
                        baseLiveBytes = com.NiceMan9018.AetherionCore.aetherion_core.gpu.buffer.DeviceArena.liveBytes();
                        int missing = primary.missingForeground();
                        check.accept("terrain: no foreground section missing before any pack (" + missing + ")", missing == 0);
                    }
                    // 5.3: chosen in Video Settings > Shader Packs, as a player would.
                    check.accept("menu: Shader Packs lists the test pack and Off",
                            menuHas(minecraft, "shader_pack:" + PACK_NAME, "shader_pack_off", "open_pack_folder"));
                    // The user's crash (2026-12-17): the pipeline is created while vanilla's uploads left unpack state set.
                    LeftoverUnpackState.armed = true;
                    check.accept("menu: choosing it and clicking Done loads it", chooseInMenu(minecraft, "shader_pack:" + PACK_NAME));
                    next(Step.WAIT_PACK);
                }
            }
            case WAIT_PACK -> {
                if (ShaderPackManager.current() != null && PackPipelines.framesRun >= framesAtLoad + 5) {
                    boolean restored = LeftoverUnpackState.disarmAndCheckRestore();
                    check.accept("pack: pipeline created with vanilla-style leftover unpack state (row length and skips "
                            + LeftoverUnpackState.VALUE + ") without crashing; uploads see tight defaults and the state is"
                            + " put back after them", restored);
                    next(Step.VERIFY);
                } else if (ticks > 200) {
                    LeftoverUnpackState.disarmAndCheckRestore();
                    check.accept("pack: loaded and running within 200 ticks", false);
                    finishWithoutPack(minecraft);
                    return true;
                }
            }
            case VERIFY -> {
                if (ticks < 3) {
                    return false;
                }
                check.accept("pack: pipeline active (" + PackPipelines.describe() + ")", PackPipelines.isActive());
                check.accept("pack: 5 programs compiled, none failed (" + PackPipelines.compiledPrograms() + ", "
                                + PackPipelines.failedPrograms() + ")",
                        PackPipelines.compiledPrograms() == 5 && PackPipelines.failedPrograms() == 0);
                checkUniforms();
                check.accept("pack: no OpenGL errors (" + PackPipelines.glErrors + ")", PackPipelines.glErrors == 0);
                check.accept("pack: portal drawn under the pack (" + PortalRenderer.portalsDrawn + ")",
                        PortalRenderer.portalsDrawn == 1);
                NativeImage packed = Screenshot.takeScreenshot(minecraft.getMainRenderTarget());
                Screenshot.grab(minecraft.gameDirectory, "aetherion_pack.png", minecraft.getMainRenderTarget(), m -> {
                });
                comparePacked(baseline, packed);
                packed.close();
                // 6.1: the pack's own settings, through Video Settings > Shader Packs > Shader pack settings.
                AetherionOptionsScreen settings = openPackSettings(minecraft);
                check.accept("pack settings: opened from Video Settings, with the pack's profile, sub-screen and slider",
                        settings != null && settings.hasOption("pack:<profile>") && settings.hasOption("pack:AE_BRIGHT")
                                && settings.hasOption("pack:AE_LEVEL") && settings.hasOption("pack:<reset>"));
                if (settings != null && settings.clickOption("pack:AE_MARK")) {
                    expectReload();
                    settings.clickDone();
                    next(Step.OPT_MARK);
                } else {
                    minecraft.setScreen(null);
                    turnPackOffThroughMenu(minecraft);
                }
            }
            case LIST_REFRESH -> {
                AetherionOptionsScreen video = keepScreen;
                boolean listed = video != null && video.hasOption("shader_pack:" + COPY_NAME);
                if (!listed && ticks <= 100) {
                    return false; // the screen checks the folder about once a second
                }
                check.accept("Shader Packs: a pack copied into the folder while Video Settings is open appears in the list"
                        + " (after " + ticks + " ticks), and the pending choice stays", listed && video.isPending("shader_pack_off"));
                boolean dropped = false;
                try {
                    Path zip = zipTestPack(minecraft);
                    video.onFilesDrop(List.of(zip));
                    dropped = Files.isRegularFile(ShaderPackManager.directory().resolve(DROP_NAME))
                            && video.hasOption("shader_pack:" + DROP_NAME);
                } catch (IOException | RuntimeException e) {
                    LOGGER.warn("[Aetherion self-test] drop", e);
                }
                check.accept("Shader Packs: a .zip dropped on the window is copied into the folder and listed at once", dropped);
                keepScreen = null;
                minecraft.setScreen(null); // closed without Done: Off is dropped, the pack stays on
                expectReload();
                AetherionOptionsScreen again = new AetherionOptionsScreen(null);
                minecraft.setScreen(again);
                boolean clicked = again.clickOption("reload_pack");
                minecraft.setScreen(null);
                if (!clicked) {
                    check.accept("Shader Packs: Reload shader pack row clicked", false);
                    endListRefresh(minecraft);
                } else {
                    next(Step.RELOAD_WAIT);
                }
            }
            case RELOAD_WAIT -> {
                ShaderPack now = ShaderPackManager.current();
                boolean reloaded = now != null && now != packBeforeReload && packBeforeReload != null
                        && now.name().equals(packBeforeReload.name());
                if (!reloaded && ticks <= 200) {
                    return false;
                }
                check.accept("Shader Packs: Reload shader pack loads the current pack again from disk", reloaded);
                endListRefresh(minecraft);
            }
            case OPT_MARK, OPT_PROFILE, OPT_RESET -> {
                ShaderPack now = ShaderPackManager.current();
                if (now != null && now != packBeforeReload && !reloadSeen) {
                    reloadSeen = true; // count frames from the swap, not from the click (loading takes frames too)
                    framesAtLoad = PackPipelines.framesRun;
                }
                boolean reloaded = reloadSeen && PackPipelines.framesRun >= framesAtLoad + 5;
                if (!reloaded) {
                    if (ticks > 200) {
                        check.accept("pack settings: the pack reloads after Done (" + step + ")", false);
                        turnPackOffThroughMenu(minecraft);
                    }
                    return false;
                }
                if (ticks < 3) {
                    return false;
                }
                String saved = savedOptionsText();
                int corner = cornerPixel(minecraft);
                String profile = now.menu().currentProfile(now.options());
                switch (step) {
                    case OPT_MARK -> {
                        check.accept(String.format(Locale.ROOT, "pack settings: Corner mark None -> Blue and Done saves it (%s),"
                                        + " reloads the pack and draws the blue mark (corner %06X)", saved.strip(), corner),
                                saved.contains("AE_MARK=1") && now.options().value("AE_MARK").equals("1") && corner == 0x0000FF);
                        AetherionOptionsScreen settings = openPackSettings(minecraft);
                        if (settings != null && settings.clickOption("pack:<profile>")) {
                            expectReload();
                            settings.clickDone();
                            next(Step.OPT_PROFILE);
                        } else {
                            check.accept("pack settings: profile row clicked", false);
                            minecraft.setScreen(null);
                            turnPackOffThroughMenu(minecraft);
                        }
                    }
                    case OPT_PROFILE -> {
                        check.accept(String.format(Locale.ROOT, "pack settings: profile Custom -> Marked sets its options (%s;"
                                        + " current profile %s; corner %06X)", saved.strip().replace('\n', ' '), profile, corner),
                                "MARKED".equals(profile) && now.options().value("AE_MARK").equals("2")
                                        && now.options().isOn("AE_BRIGHT") && corner == 0x00FF00);
                        AetherionOptionsScreen settings = openPackSettings(minecraft);
                        boolean confirmed = false;
                        if (settings != null && settings.clickOption("pack:<reset>")) {
                            expectReload();
                            confirmed = pressYes(minecraft);
                        }
                        if (confirmed) {
                            next(Step.OPT_RESET);
                        } else {
                            check.accept("pack settings: Reset to defaults asks and is confirmed", false);
                            minecraft.setScreen(null);
                            turnPackOffThroughMenu(minecraft);
                        }
                    }
                    default -> {
                        if (minecraft.screen != null) {
                            minecraft.setScreen(null);
                        }
                        check.accept(String.format(Locale.ROOT, "pack settings: Reset to defaults (confirmed) clears the saved"
                                        + " values and the mark (%d bytes saved; corner %06X)", saved.length(), corner),
                                saved.isBlank() && now.options().value("AE_MARK").equals("0") && !now.options().isOn("AE_BRIGHT")
                                        && corner != 0x0000FF && corner != 0x00FF00);
                        beginListRefresh(minecraft);
                    }
                }
            }
            case PACK_OFF -> {
                if (ticks == 3) {
                    check.accept("pack: pipeline stops when the pack is off", !PackPipelines.isActive());
                    NativeImage off = Screenshot.takeScreenshot(minecraft.getMainRenderTarget());
                    int w = off.getWidth();
                    int h = off.getHeight();
                    double ground = meanDifference(baseline, off, w * 3 / 100, h * 60 / 100, w * 12 / 100, h * 90 / 100, false);
                    check.accept(String.format(Locale.ROOT, "pack: frame back to normal with the pack off (mean difference %.1f)",
                            ground), ground < 6.0);
                    off.close();
                    try {
                        install(GBUFFERS_ROOT, GBUFFERS_PACK_NAME, GBUFFERS_FILES);
                    } catch (IOException e) {
                        check.accept("gbuffers: self-test pack installed (" + e + ")", false);
                        finishWithoutPack(minecraft);
                        return true;
                    }
                    // Clouds would cover the sky pixel the check reads (they route to gbuffers_clouds).
                    savedClouds = minecraft.options.cloudStatus().get();
                    minecraft.options.cloudStatus().set(CloudStatus.OFF);
                    placeProps(minecraft);
                    // 4c.3: the whole stage runs with "Terrain Renderer" off; the pack still gets Aetherion's.
                    savedTerrainRenderer = AetherionConfig.terrainRenderer;
                    // Through the setter: selecting the pack saves the config and the file watcher's reload would
                    // put an in-memory-only false back to the file's true before the renderer is rebuilt.
                    AetherionConfig.setTerrainRenderer(false);
                    framesAtLoad = PackPipelines.framesRun;
                    ShaderPackManager.select(GBUFFERS_PACK_NAME, message -> LOGGER.info("[Aetherion self-test] {}", message));
                    next(Step.GB_WAIT);
                }
            }
            case GB_WAIT -> {
                if (ShaderPackManager.current() != null && PackPipelines.framesRun >= framesAtLoad + 5
                        && ticks >= REBUILD_TICKS) {
                    // 4c.4: count shadow rebuilds from here, once the chunks' own rebuild has been over for 10
                    // ticks (a slow pack load leaves less of the fixed wait). Never quiet: the check fails.
                    int[] settle = PackPipelines.shadowStats();
                    // Only ticks with a shadow pass count: a slow graphics card draws less than one frame per tick.
                    if (settle[3] != shadowRebuildsAtSettle) {
                        idleTicks = 0;
                    } else if (settle[0] != shadowPassesAtSettle) {
                        idleTicks++;
                    }
                    shadowPassesAtSettle = settle[0];
                    shadowRebuildsAtSettle = settle[3];
                    if (ticks % 100 == 0) {
                        TerrainRenderer terrain = TerrainRenderer.primary();
                        LOGGER.info("[Aetherion self-test] shadow commands: quiet for {} ticks, {} rebuilds, {} passes; {}", idleTicks,
                                settle[3], settle[0], terrain == null ? "no terrain" : terrain.idleDiagnostics());
                    }
                    // Work is handed out per frame, so a slow graphics card needs longer until all chunks are there.
                    if (idleTicks < 10 && ticks <= 1600) {
                        return false;
                    }
                    LOGGER.info("[Aetherion self-test] shadow commands: quiet for {} ticks after {} ticks; {}", idleTicks, ticks,
                            TerrainRenderer.primary() == null ? "no terrain" : TerrainRenderer.primary().loadingReport());
                    next(Step.GB_VERIFY);
                } else if (ticks > 400) {
                    check.accept("gbuffers: loaded and running within 400 ticks", false);
                    finishWithoutPack(minecraft);
                    return true;
                }
            }
            case GB_VERIFY -> {
                if (ticks < 3) {
                    return false;
                }
                verifyGbuffers(minecraft);
                // Phase 7.3: the ids above reached the pack per vertex, without a flush per object.
                int withRuns = com.NiceMan9018.AetherionCore.aetherion_core.shader.geometry.DrawIdRuns.drawsWithRuns;
                check.accept("gbuffers: entity and block entity draws carry per-vertex draw ids (" + withRuns + " draws)",
                        withRuns > 0);
                int outOfPhase = com.NiceMan9018.AetherionCore.aetherion_core.shader.geometry.DrawIdRuns.drawsOutOfPhase;
                check.accept("gbuffers: no entity or block entity batch drawn after its phase (" + outOfPhase + ")",
                        outOfPhase == 0);
                // IP.3: shaders.properties switches for the sky and the overlays, with Iris's defaults.
                check.accept("draw settings: the pack's sky program draws the horizon (" + Horizon.packDraws + " draws)", Horizon.packDraws > 0);
                check.accept("draw settings: the pack's clouds=off replaces the player's setting",
                        minecraft.options.getCloudsType() == net.minecraft.client.CloudStatus.OFF);
                check.accept("draw settings: vignette and underwater overlay off unless asked, sun and sky on",
                        !PackDrawSettings.vignette() && !PackDrawSettings.underwaterOverlay()
                                && PackDrawSettings.sun() && PackDrawSettings.sky());
                verifyPbrAndWaterDepth();
                verifyScaledPass();
                verifyCenterDepthAndBinding(minecraft);
                // 4c.2: the hand. Vanilla draws it only with the GUI shown: an empty main hand (the arm)
                // and light-blue stained glass in the off hand (a translucent block).
                minecraft.options.hideGui = false;
                setHands(minecraft, ItemStack.EMPTY, new ItemStack(Items.LIGHT_BLUE_STAINED_GLASS));
                next(Step.GB_HAND);
            }
            case GB_HAND -> {
                if (ticks < 30) {
                    return false;
                }
                verifyHand(minecraft);
                TerrainRenderer terrainUnderPack = TerrainRenderer.primary();
                // The flag, not the setting: selecting the pack saves the config, and the reload reads the
                // saved value back over the test's temporary one.
                check.accept(String.format(Locale.ROOT, "gbuffers: with Terrain Renderer off, the pack still draws through"
                                + " Aetherion's renderer with the extended vertex (renderer %s, created with the setting off %s,"
                                + " extended %s)", terrainUnderPack != null, terrainUnderPack != null && terrainUnderPack.forcedByPack(),
                                terrainUnderPack != null && terrainUnderPack.extendedVertices()),
                        terrainUnderPack != null && terrainUnderPack.forcedByPack() && terrainUnderPack.extendedVertices());
                if (terrainUnderPack != null) {
                    packGeometry = terrainUnderPack.arenaUsedBytes();
                    packUnreachable = terrainUnderPack.unreachableShare();
                    int missing = terrainUnderPack.missingForeground();
                    check.accept("terrain: no foreground section missing with the pack on (" + missing + ")", missing == 0);
                    // 7.5: translucent sorting with the extended (36-byte) vertex.
                    TerrainRenderer.TranslucentAudit audit = terrainUnderPack.auditTranslucency(
                            minecraft.gameRenderer.getMainCamera().getPosition());
                    check.accept(String.format(Locale.ROOT, "gbuffers: translucent sections sorted with the extended vertex"
                                    + " (%d sections, %d quads: %d out of order, %d draw order pairs, %d stale)", audit.sections(),
                                    audit.quads(), audit.quadErrors(), audit.orderErrors(), audit.stale()),
                            audit.sections() > 0 && audit.quadErrors() == 0 && audit.orderErrors() == 0 && audit.stale() == 0);
                }
                setHands(minecraft, null, null);
                next(Step.GB_GLINT);
            }
            case GB_GLINT -> {
                // The user's crash (2026-12-18): an enchanted item in the hand asks for its glint and itself
                // at once; the hand pass's single shared buffer ended the first ("Not building!"), and the
                // pack was switched off.
                if (ticks == 2) {
                    ItemStack sword = new ItemStack(Items.DIAMOND_SWORD);
                    sword.set(net.minecraft.core.component.DataComponents.ENCHANTMENT_GLINT_OVERRIDE, true);
                    setHands(minecraft, sword, ItemStack.EMPTY);
                    glintFramesAt = PackPipelines.framesRun;
                    return false;
                }
                if (ticks < 30) {
                    return false;
                }
                int frames = PackPipelines.framesRun - glintFramesAt;
                check.accept(String.format(Locale.ROOT, "hand: an enchanted sword in the main hand draws with its glint and the pack stays on"
                                + " (pack on %s, %d frames, glint drawn %s)", PackPipelines.isActive(), frames,
                                com.NiceMan9018.AetherionCore.aetherion_core.shader.pipeline.HandPass.drewGlint()),
                        PackPipelines.isActive() && frames > 10
                                && com.NiceMan9018.AetherionCore.aetherion_core.shader.pipeline.HandPass.drewGlint());
                minecraft.options.hideGui = true;
                setHands(minecraft, null, null);
                // 5.3: shadowEntities=true (Complementary's default) with the shadow-camera culling.
                savedShadowEntities = PackPipelines.setShadowEntities(true);
                next(Step.GB_SHADOW_ENTITIES);
            }
            case GB_SHADOW_ENTITIES -> {
                if (ticks < 5) {
                    return false;
                }
                if (ticks == 5) {
                    verifyShadowEntities(minecraft);
                    placeHerd(minecraft);
                    irisProbe().start();
                    return false;
                }
                // 9.1: a buffer per render type in the shadow pass; the same map as vanilla's shared buffer.
                if (ticks == 25) {
                    roundShadowsBefore = PackPipelines.roundShadowsDrawn;
                    // The Iris API layer: called by name like an Iris-aware mod, while the herd is drawn.
                    IrisApiProbe probe = irisProbe();
                    probe.stop();
                    check.accept(String.format(Locale.ROOT, "Iris API: under the pack, entities drawn in the shadow pass %d, in the main"
                                    + " pass %d; shader pack in use answered %d times, not in use %d", probe.shadowRenders,
                                    probe.mainRenders, probe.inUseAnswers, probe.notInUseAnswers),
                            probe.shadowRenders >= herd.size() && probe.mainRenders >= herd.size() && probe.notInUseAnswers == 0);
                    groupedDraws = PackPipelines.shadowEntityDraws();
                    groupedTexels = entityTexels();
                    PackPipelines.setGroupShadowEntities(false);
                    return false;
                }
                if (ticks < 30) {
                    return false;
                }
                int leftOut = PackPipelines.roundShadowsLeftOut;
                int round = PackPipelines.roundShadowsDrawn - roundShadowsBefore;
                check.accept("shadow entities: vanilla's round shadows are left out under a pack with a shadow pass (" + leftOut
                        + " left out, " + round + " drawn)", leftOut > 0 && round == 0);
                int sharedDraws = PackPipelines.shadowEntityDraws();
                int sharedTexels = entityTexels();
                PackPipelines.setGroupShadowEntities(true);
                int drawn = PackPipelines.shadowStats()[2];
                check.accept(String.format(Locale.ROOT, "shadow entities: a buffer per render type draws %d times for %d entities,"
                                + " vanilla's shared buffer %d times; entity texels in the shadow map %d vs %d", groupedDraws, drawn,
                                sharedDraws, groupedTexels, sharedTexels),
                        herd.size() >= 8 && groupedDraws > 0 && groupedDraws < sharedDraws && sharedDraws - groupedDraws >= herd.size() / 2
                                && groupedTexels > 100 && Math.abs(groupedTexels - sharedTexels) <= Math.max(groupedTexels, sharedTexels) / 10);
                removeHerd(minecraft);
                PackPipelines.setShadowEntities(savedShadowEntities);
                savedBobView = minecraft.options.bobView().get();
                minecraft.options.bobView().set(true);
                next(Step.GB_BOB);
            }
            case GB_BOB -> {
                walkInPlace(minecraft.player); // a mid-stride bob, every tick
                if (ticks < 10) {
                    return false;
                }
                verifyBobInModelView();
                minecraft.player.walkDistO = minecraft.player.walkDist;
                minecraft.player.oBob = minecraft.player.bob = 0.0F;
                minecraft.options.bobView().set(savedBobView);
                // IP.3 / B12: at night, so vanilla draws its stars.
                starDrawsBefore = PackPipelines.starDraws;
                setDayTime(minecraft, 18000L);
                next(Step.GB_STARS);
            }
            case GB_STARS -> {
                // The server tells the client the time once a second; a slow graphics card then needs a moment to
                // draw a frame at night.
                if (ticks < 20 || PackPipelines.starDraws == starDrawsBefore && ticks < 100) {
                    return false;
                }
                int stars = PackPipelines.starDraws - starDrawsBefore;
                check.accept("draw settings: the pack's sky program draws vanilla's stars (" + stars + " draws)", stars > 0);
                int[] particles = PackPipelines.particlePasses;
                check.accept("draw settings: opaque particles are drawn before deferred, the others after it (" + particles[0]
                        + " and " + particles[1] + " passes, " + PackPipelines.particleOrdering() + ")",
                        particles[0] > 100 && Math.abs(particles[0] - particles[1]) <= 2);
                setDayTime(minecraft, 6000L); // the time the whole test is pinned to
                // 8.1: the Shaders tab's limits, through the setters (selecting a pack reloads the config file).
                savedShadowResolution = AetherionConfig.shadowResolution;
                savedShadowDistanceCap = AetherionConfig.shadowDistanceCap;
                AetherionConfig.setShadowResolution(512);
                AetherionConfig.setShadowDistanceCap(2);
                reloadPackForLimits();
                next(Step.GB_LIMITS);
            }
            case GB_LIMITS -> {
                if (!packReloaded(ticks)) {
                    return false;
                }
                verifyShadowLimits("with Shadow Resolution 512 and Shadow Distance Cap 2 chunks", 512, 32.0F);
                AetherionConfig.setShadowResolution(0);
                AetherionConfig.setShadowDistanceCap(0);
                reloadPackForLimits();
                next(Step.GB_LIMITS_BACK);
            }
            case GB_LIMITS_BACK -> {
                if (!packReloaded(ticks)) {
                    return false;
                }
                verifyShadowLimits("back to Pack default", 1024, 64.0F);
                restoreShadowLimits();
                savedRenderScale = AetherionConfig.shaderRenderScale;
                AetherionConfig.setShaderRenderScale(100);
                next(Step.GB_FOG);
            }
            case GB_FOG -> {
                // B16: a pack draws its own fog, so vanilla's (blindness: a few blocks) must not hide terrain.
                TerrainRenderer fogged = TerrainRenderer.primary();
                if (fogStart < 0) {
                    // The reload's sections settle first: as many visible for 20 ticks (400 at most).
                    fogQuiet = fogged.stats.visible == visibleBeforeFog ? fogQuiet + 1 : 0;
                    visibleBeforeFog = fogged.stats.visible;
                    if (ticks < 40 || fogQuiet < 20 && ticks < 400) {
                        return false;
                    }
                    fogStart = ticks;
                    LOGGER.info("[Aetherion self-test] fog check: {} sections visible, unchanged for {} ticks, after {} ticks",
                            visibleBeforeFog, fogQuiet, ticks);
                    minecraft.player.addEffect(new net.minecraft.world.effect.MobEffectInstance(
                            net.minecraft.world.effect.MobEffects.BLINDNESS, 200));
                } else if (ticks == fogStart + 30) {
                    float end = fogged.frameFog().end;
                    int visible = fogged.stats.visible;
                    check.accept(String.format(Locale.ROOT, "gbuffers: vanilla's fog hides no terrain under a pack (blindness fog"
                                    + " ends at %.0f blocks; %d sections visible, %d before)", end, visible, visibleBeforeFog),
                            end < 32.0F && visibleBeforeFog > 20 && visible >= visibleBeforeFog * 9 / 10);
                    minecraft.player.removeEffect(net.minecraft.world.effect.MobEffects.BLINDNESS);
                } else if (ticks == fogStart + 60) {
                    installTestMaps();
                    next(Step.GB_PBR);
                }
            }
            case GB_PBR -> {
                if (ticks < 23) {
                    return false; // some animation ticks after the maps loaded
                }
                verifyTestMaps(minecraft);
                PbrTextures.filesForTest = null;
                PbrTextures.clear();
                next(Step.GB_SCALE);
            }
            case GB_SCALE -> {
                if (!scaleStep(minecraft, ticks)) {
                    return false;
                }
                next(Step.GB_ALPHA);
            }
            case GB_ALPHA -> {
                if (!alphaStep(minecraft, ticks)) {
                    return false;
                }
                // IP.6: new tags from the server rebuild the chunks only if an id changed.
                boolean unchanged = !ShaderPackManager.refreshBlockTags();
                com.NiceMan9018.AetherionCore.aetherion_core.material.MaterialTable.install(new int[0]);
                boolean changed = ShaderPackManager.refreshBlockTags();
                check.accept("block tags: resolved again when the server sends tags, chunks rebuilt only for changed ids ("
                        + unchanged + ", " + changed + ")", unchanged && changed);
                verifyBlockTags();
                // The same fallback textures and depth copies on the GL 3.3 terrain path.
                savedCompat = AetherionConfig.forceCompatBackend;
                AetherionConfig.forceCompatBackend = true;
                minecraft.levelRenderer.allChanged();
                next(Step.GB_COMPAT);
            }
            case GB_COMPAT -> {
                TerrainRenderer primary = TerrainRenderer.primary();
                boolean rebuilt = primary != null && primary.tier() == GlCapabilities.Tier.COMPAT && primary.stats.visible > 0
                        && primary.unbuiltVisible() == 0;
                idleTicks = rebuilt ? idleTicks + 1 : 0;
                if (idleTicks >= 20 || ticks > TIMEOUT_TICKS) {
                    check.accept("gbuffers: terrain rebuilt on the GL 3.3 path under the pack ("
                            + (primary == null ? "no renderer" : primary.tier()) + ")", rebuilt);
                    if (rebuilt) {
                        verifyPbrAndWaterDepth();
                    }
                    AetherionConfig.forceCompatBackend = savedCompat;
                    restoreTerrainRenderer();
                    removeProps(minecraft);
                    if (!PackPipelines.customImagesActive()) {
                        check.accept("custom images: skipped, the context has no compute shaders (GL 4.3) or texture clearing", true);
                        ShaderPackManager.disable();
                        next(Step.GB_OFF);
                        return false;
                    }
                    try {
                        install(IMAGES_ROOT, IMAGES_PACK_NAME, IMAGES_FILES);
                    } catch (IOException e) {
                        check.accept("custom images: self-test pack installed (" + e + ")", false);
                        ShaderPackManager.disable();
                        next(Step.GB_OFF);
                        return false;
                    }
                    selectAndAwait(IMAGES_PACK_NAME);
                    next(Step.CI_WAIT);
                }
            }
            case CI_WAIT -> {
                if (newPackRunning(20)) {
                    next(Step.CI_VERIFY);
                } else if (ticks > 400) {
                    check.accept("custom images: pack loaded and running within 400 ticks", false);
                    PackPipelines.customImages = true;
                    ShaderPackManager.disable();
                    next(Step.GB_OFF);
                }
            }
            case CI_VERIFY -> {
                verifyCustomImages();
                verifyStorageBuffers();
                // SB.3: the same pack loaded again must give the old buffers back, not hold two sets.
                sbSetBytes = PackPipelines.storageBufferStats()[2];
                selectAndAwait(IMAGES_PACK_NAME);
                next(Step.SB_RELOAD_WAIT);
            }
            case SB_RELOAD_WAIT -> {
                if (newPackRunning(10) || ticks > 400) {
                    long[] stats = PackPipelines.storageBufferStats();
                    long[] live = PackPipelines.liveStorageBuffers();
                    long[] far = PackPipelines.farStorageBuffers();
                    check.accept(String.format(Locale.ROOT, "storage buffers: loading the pack again gives the old buffers back"
                                    + " (live %d buffers, %d bytes, of these %d for worlds behind portals; this load %d buffers, %d bytes; first load %d bytes)",
                                    live[0], live[1], far[0], stats[0], stats[2], sbSetBytes),
                            stats[0] == 3 && live[0] == 3 + far[0]
                                    && live[1] == stats[2] + far[1] && stats[2] == sbSetBytes);
                    // SB.3: too little free video memory: none of the buffers are made, the reason is kept and
                    // shown, and the pack still runs (with its images) and draws without GL errors.
                    com.NiceMan9018.AetherionCore.aetherion_core.shader.pipeline.VideoMemory.availableOverrideForTest = 64L << 20;
                    PackPipelines.takeLastStorageBufferRefusal();
                    sbGlErrors = PackPipelines.glErrors;
                    selectAndAwait(IMAGES_PACK_NAME);
                    next(Step.SB_BUDGET_WAIT);
                }
            }
            case SB_BUDGET_WAIT -> {
                if (newPackRunning(20) || ticks > 400) {
                    long[] stats = PackPipelines.storageBufferStats();
                    long[] live = PackPipelines.liveStorageBuffers();
                    int[] images = PackPipelines.customImageStats();
                    String refusal = PackPipelines.storageBufferRefusal();
                    String line = PackPipelines.packMemoryLine();
                    int errors = PackPipelines.glErrors - sbGlErrors;
                    com.NiceMan9018.AetherionCore.aetherion_core.shader.pipeline.VideoMemory.availableOverrideForTest = -1L;
                    String last = PackPipelines.takeLastStorageBufferRefusal();
                    check.accept(String.format(Locale.ROOT, "storage buffers: with too little free video memory (64 MiB, 256 kept"
                                    + " spare) none are made, the reason is kept, and the pack still runs with its images (running %s,"
                                    + " buffers %d, live %d, images %d, GL errors %d; reason: %s; F3: %s)", PackPipelines.isActive(),
                                    stats[0], live[0], images[0], errors, refusal, line),
                            PackPipelines.isActive() && stats[0] == 0 && live[0] == 0 && live[1] == 0 && images[0] == 4 && errors == 0
                                    && refusal != null && refusal.contains("MiB") && last != null
                                    && line != null && line.contains("not made"));
                    // Negative control (SB.1): storage buffers alone off; the pack loads without IRIS_FEATURE_SSBO,
                    // gets no buffers, and keeps its images.
                    PackPipelines.storageBuffers = false;
                    selectAndAwait(IMAGES_PACK_NAME);
                    next(Step.SB_OFF_WAIT);
                }
            }
            case SB_OFF_WAIT -> {
                if (newPackRunning(10) || ticks > 400) {
                    long[] buffers = PackPipelines.storageBufferStats();
                    int[] images = PackPipelines.customImageStats();
                    var current = ShaderPackManager.current();
                    boolean flag = current != null && current.environment().defines().containsKey("IRIS_FEATURE_SSBO");
                    check.accept(String.format(Locale.ROOT, "storage buffers (negative control): switched off, the pack loads"
                                    + " without IRIS_FEATURE_SSBO and gets no buffers, images kept (running %s, flag %s, buffers %d,"
                                    + " images %d)", PackPipelines.isActive(), flag, buffers[0], images[0]),
                            PackPipelines.isActive() && current != null && !flag && buffers[0] == 0 && images[0] == 4);
                    PackPipelines.storageBuffers = true;
                    // Negative control: without the feature the same pack loads without the flag, so it declares
                    // no images, runs no compute programs, and still draws.
                    PackPipelines.customImages = false;
                    selectAndAwait(IMAGES_PACK_NAME);
                    next(Step.CI_OFF_WAIT);
                }
            }
            case CI_OFF_WAIT -> {
                if (newPackRunning(10) || ticks > 400) {
                    int[] stats = PackPipelines.customImageStats();
                    var current = ShaderPackManager.current();
                    check.accept(String.format(Locale.ROOT, "custom images (negative control): switched off, the pack loads"
                                    + " without IRIS_FEATURE_CUSTOM_IMAGES and makes no images or compute programs (running %s,"
                                    + " flag %s, images %d, computes %d)", PackPipelines.isActive(),
                                    current != null && current.environment().defines().containsKey("IRIS_FEATURE_CUSTOM_IMAGES"),
                                    stats[0], stats[2]),
                            PackPipelines.isActive() && current != null
                                    && !current.environment().defines().containsKey("IRIS_FEATURE_CUSTOM_IMAGES")
                                    && stats[0] == 0 && stats[2] == 0);
                    PackPipelines.customImages = true;
                    ShaderPackManager.disable();
                    next(Step.GB_OFF);
                }
            }
            case GB_OFF -> {
                if (ticks == 20) {
                    long[] live = PackPipelines.liveStorageBuffers();
                    check.accept(String.format(Locale.ROOT, "storage buffers: every buffer given back once the pack is off"
                            + " (live %d buffers, %d bytes)", live[0], live[1]), live[0] == 0 && live[1] == 0);
                }
                TerrainRenderer primary = TerrainRenderer.primary();
                boolean rebuilt = settled(primary);
                idleTicks = rebuilt ? idleTicks + 1 : 0;
                if (idleTicks >= 20 || ticks > TIMEOUT_TICKS) {
                    check.accept("gbuffers: Aetherion terrain back when the pack is off", rebuilt);
                    check.accept("shadow entities: vanilla's round shadows are allowed again with the pack off ("
                            + PackPipelines.roundShadowsDrawn + " drawn this session)", !PackPipelines.replacesEntityShadows());
                    check.accept("Iris API: no shader pack in use, and no shadow pass, with the pack off",
                            !irisProbe().shaderPackInUse() && !net.irisshaders.iris.api.v0.IrisApi.getInstance().isRenderingShadowPass());
                    net.irisshaders.iris.api.v0.IrisTextVertexSink sink = net.irisshaders.iris.api.v0.IrisApi.getInstance()
                            .createTextVertexSink(2, java.nio.ByteBuffer::allocateDirect);
                    sink.quad(0, 0, 8, 8, 0, 0xFFFFFFFF, 0, 0, 1, 1, 0xF000F0);
                    check.accept("Iris API: the text sink writes " + sink.getUnderlyingByteBuffer().position() + " bytes a glyph in "
                                    + sink.getUnderlyingVertexFormat() + " (expected 112)",
                            sink.getUnderlyingByteBuffer().position() == 4 * sink.getUnderlyingVertexFormat().getVertexSize()
                                    && sink.getUnderlyingByteBuffer().capacity() == 2 * 4 * sink.getUnderlyingVertexFormat().getVertexSize());
                    verifyGeometryAfterToggle(primary);
                    NativeImage off = Screenshot.takeScreenshot(minecraft.getMainRenderTarget());
                    int w = off.getWidth();
                    int h = off.getHeight();
                    check.accept("the window kept its size during the test (" + baseline.getWidth() + "x" + baseline.getHeight()
                            + ", now " + w + "x" + h + ")", w == baseline.getWidth() && h == baseline.getHeight());
                    w = Math.min(w, baseline.getWidth());
                    h = Math.min(h, baseline.getHeight());
                    double ground = meanDifference(baseline, off, w * 3 / 100, h * 60 / 100, w * 12 / 100, h * 90 / 100, false);
                    check.accept(String.format(Locale.ROOT, "gbuffers: frame back to normal with the pack off (mean difference %.1f)",
                            ground), ground < 6.0);
                    off.close();
                    if (startRealPack(minecraft)) {
                        // The screenshot shows the hand too (4c.2): GUI on, the arm and held glass.
                        minecraft.options.hideGui = false;
                        setHands(minecraft, ItemStack.EMPTY, new ItemStack(Items.LIGHT_BLUE_STAINED_GLASS));
                        next(Step.REAL_WAIT);
                        return false;
                    }
                    finishWithoutPack(minecraft);
                    return true;
                }
            }
            case REAL_WAIT -> {
                TerrainRenderer primary = TerrainRenderer.primary();
                boolean ready = ShaderPackManager.current() != null && PackPipelines.framesRun >= framesAtLoad + 20
                        && primary != null && primary.unbuiltVisible() == 0;
                idleTicks = ready ? idleTicks + 1 : 0;
                if (idleTicks >= 60 || ticks > TIMEOUT_TICKS) {
                    verifyRealPack(minecraft);
                    setHands(minecraft, null, null);
                    next(Step.REAL_SHADOW_CULL);
                }
            }
            case REAL_SHADOW_CULL -> {
                if (shadowCullStep(minecraft, ticks)) {
                    next(Step.REAL_IRIS);
                }
            }
            case REAL_IRIS -> {
                if (irisStep(minecraft, ticks)) {
                    next(Step.REAL_WSR);
                }
            }
            case REAL_WSR -> {
                if (wsrStep(minecraft, ticks)) {
                    // 6.1: the real pack's settings screen, for a look (screenshots, no checks).
                    realSettings = openPackSettings(minecraft);
                    next(Step.REAL_SETTINGS);
                }
            }
            case REAL_SETTINGS, REAL_SETTINGS_SUB -> {
                if (ticks < 10) {
                    return false;
                }
                boolean sub = step == Step.REAL_SETTINGS_SUB;
                if (realSettings != null && minecraft.screen == realSettings) {
                    String file = sub ? "aetherion_pack_settings_sub.png" : "aetherion_pack_settings.png";
                    Screenshot.grab(minecraft.gameDirectory, file, minecraft.getMainRenderTarget(), m -> {
                    });
                    LOGGER.info("[Aetherion self-test] real pack settings: screenshot run/screenshots/{}", file);
                }
                ShaderPack pack = ShaderPackManager.current();
                String link = pack == null ? null : pack.menu().screens().get(PackMenu.MAIN).stream()
                        .filter(item -> item instanceof PackMenu.Link).map(item -> ((PackMenu.Link) item).screen())
                        .skip(1).findFirst().orElse(null); // Complementary: the first link is its information page
                if (!sub && realSettings != null && link != null && realSettings.clickOption("screen:" + link)) {
                    next(Step.REAL_SETTINGS_SUB);
                    return false;
                }
                minecraft.setScreen(null);
                realSettings = null;
                finishWithoutPack(minecraft);
                return true;
            }
            case DONE -> {
                return true;
            }
        }
        return false;
    }

    /**
     * composite2 wrote {@code vec4(aeCheck, worldTime, sunPosition.y)} into colortex4. The values of
     * the last frame are still in {@link PackPipelines#values()} (ticks run between frames).
     */
    private void checkUniforms() {
        float[] pixel = PackPipelines.readTargetPixel(4);
        UniformValues v = PackPipelines.values();
        double[] custom = PackPipelines.customUniform("aeCheck");
        if (pixel == null || custom == null) {
            check.accept("pack: uniform check pass ran (" + (pixel != null) + ", " + (custom != null) + ")", false);
            return;
        }
        float expectedX = v.viewWidth / 2.0F + 1.0F;
        float expectedY = v.frameCounter % 8;
        check.accept(String.format(Locale.ROOT, "pack: custom uniform reaches the shader (%.1f, %.0f; expected %.1f, %.0f)",
                pixel[0], pixel[1], expectedX, expectedY), pixel[0] == expectedX && pixel[1] == expectedY);
        long worldTime = Math.floorMod(v.dayTime, 24000L);
        check.accept(String.format(Locale.ROOT, "pack: int built-in worldTime (%.0f; expected %d)", pixel[2], worldTime),
                pixel[2] == worldTime);
        check.accept(String.format(Locale.ROOT, "pack: sunPosition.y (%.3f; expected %.3f)", pixel[3], v.sunPosition.y),
                Math.abs(pixel[3] - v.sunPosition.y) < 1e-3);
    }

    /**
     * Phase 4b.5a: the world's draws go through the pack's gbuffers programs. Each program writes
     * {@code (renderStage, marker)} into colortex5 and the vanilla-style colour into colortex0, which
     * reaches the screen (the pack has no composite or final). Read away from the portal.
     */
    /**
     * The fallback PBR textures and the water depth copies, on the current terrain path. Without a
     * PBR resource pack, {@code normals} must read flat (128,128,255,255) and {@code specular}
     * (0,0,0,0) in terrain (colortex11/12 from gbuffers_terrain) and entity draws (the pig,
     * gbuffers_entities). On water (translucent stage), depthtex0 holds the water surface and
     * depthtex1 the terrain behind it (colortex10 from composite = depthtex0, 1, 2).
     */
    private void verifyPbrAndWaterDepth() {
        TerrainRenderer terrain = TerrainRenderer.primary();
        String path = terrain == null ? "no renderer" : terrain.tier() == GlCapabilities.Tier.MODERN ? "GL 4.5" : "GL 3.3";
        PackPipelines.TargetImage stages = PackPipelines.readTarget(5);
        PackPipelines.TargetImage normals = PackPipelines.readTarget(11);
        PackPipelines.TargetImage speculars = PackPipelines.readTarget(12);
        PackPipelines.TargetImage depths = PackPipelines.readTarget(10);
        if (stages == null || normals == null || speculars == null || depths == null) {
            check.accept(path + ": colortex5, 10, 11 and 12 read back", false);
            return;
        }
        float[] st = stages.data();
        float[] n = normals.data();
        float[] sp = speculars.data();
        float[] d = depths.data();
        float half = 127.0F / 255.0F;
        int terrainPixels = 0, terrainNormals = 0, terrainSpecular = 0;
        int entityPixels = 0, entityNormals = 0, entitySpecular = 0;
        int water = 0, waterSeparated = 0;
        float[] firstBadNormal = null;
        float[] firstBadSpecular = null;
        for (int i = 0; i + 3 < st.length && i + 3 < n.length && i + 3 < d.length; i += 4) {
            int stage = Math.round(st[i]);
            float marker = st[i + 1];
            boolean flat = Math.abs(n[i] - half) < 0.002F && Math.abs(n[i + 1] - half) < 0.002F && n[i + 2] > 0.998F && n[i + 3] > 0.998F;
            boolean black = sp[i] < 0.002F && sp[i + 1] < 0.002F && sp[i + 2] < 0.002F && sp[i + 3] < 0.002F;
            if (marker == 1.0F && stage >= 8 && stage <= 10) {
                terrainPixels++;
                terrainNormals += flat ? 1 : 0;
                terrainSpecular += black ? 1 : 0;
            } else if (marker == 5.0F && st[i + 2] == 50001.0F) {
                entityPixels++;
                entityNormals += flat ? 1 : 0;
                entitySpecular += black ? 1 : 0;
            } else if (marker == 1.0F && stage == 17) {
                water++;
                waterSeparated += d[i] < d[i + 1] - 1.0e-6F ? 1 : 0;
            } else {
                continue;
            }
            if (!flat && firstBadNormal == null) {
                firstBadNormal = new float[]{n[i], n[i + 1], n[i + 2], n[i + 3]};
            }
            if (!black && firstBadSpecular == null && stage != 17) {
                firstBadSpecular = new float[]{sp[i], sp[i + 1], sp[i + 2], sp[i + 3]};
            }
        }
        String badN = firstBadNormal == null ? "" : ", first other " + Arrays.toString(scale(firstBadNormal));
        String badS = firstBadSpecular == null ? "" : ", first other " + Arrays.toString(scale(firstBadSpecular));
        check.accept(String.format(Locale.ROOT, "gbuffers %s: normals fallback reads 127,127,255,255 in terrain (%d of %d pixels)"
                + " and entities (%d of %d)%s", path, terrainNormals, terrainPixels, entityNormals, entityPixels, badN),
                terrainPixels > 10000 && terrainNormals == terrainPixels && entityPixels > 100 && entityNormals == entityPixels);
        check.accept(String.format(Locale.ROOT, "gbuffers %s: specular fallback reads 0,0,0,0 in terrain (%d of %d pixels)"
                + " and entities (%d of %d)%s", path, terrainSpecular, terrainPixels, entitySpecular, entityPixels, badS),
                terrainPixels > 10000 && terrainSpecular == terrainPixels && entityPixels > 100 && entitySpecular == entityPixels);
        check.accept(String.format(Locale.ROOT, "gbuffers %s: on water, depthtex0 is the surface and depthtex1 the terrain behind"
                + " it (%d of %d water pixels have depthtex0 < depthtex1)", path, waterSeparated, water),
                water > 1000 && waterSeparated >= water * 99 / 100);
    }

    /** ABGR colours of the test maps. */
    private static final int TEST_NORMAL = 0xFFCC6633;
    private static final int TEST_SPECULAR = 0x64321EC8;
    private static final int TEST_FRAME_0 = 0xFF000010;
    private static final int TEST_FRAME_1 = 0xFF000020;

    /** IP.6: normal and specular maps for the ground, the pig and (two frames of 3 ticks) still water. */
    private void installTestMaps() {
        java.util.Map<ResourceLocation, byte[]> files = new java.util.HashMap<>();
        for (String name : List.of("block/grass_block_top", "block/dirt", "block/stone", "block/sand", "block/gravel",
                "block/oak_leaves", "block/birch_leaves", "block/spruce_leaves", "entity/pig/pig")) {
            files.put(ResourceLocation.withDefaultNamespace("textures/" + name + "_n.png"), png(8, 8, TEST_NORMAL, TEST_NORMAL));
            files.put(ResourceLocation.withDefaultNamespace("textures/" + name + "_s.png"), png(16, 16, TEST_SPECULAR, TEST_SPECULAR));
        }
        ResourceLocation water = ResourceLocation.withDefaultNamespace("textures/block/water_still_n.png");
        files.put(water, png(16, 32, TEST_FRAME_0, TEST_FRAME_1));
        files.put(water.withSuffix(".mcmeta"), "{\"animation\":{\"frametime\":3}}".getBytes(java.nio.charset.StandardCharsets.UTF_8));
        PbrTextures.clear();
        PbrTextures.filesForTest = files;
    }

    /** A png whose upper and lower half have one colour each. */
    private static byte[] png(int width, int height, int upper, int lower) {
        try (NativeImage image = new NativeImage(width, height, false)) {
            image.fillRect(0, 0, width, height / 2, upper);
            image.fillRect(0, height / 2, width, height / 2, lower);
            return image.asByteArray();
        } catch (IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }

    private void verifyTestMaps(Minecraft minecraft) {
        PackPipelines.TargetImage stages = PackPipelines.readTarget(5);
        PackPipelines.TargetImage normals = PackPipelines.readTarget(11);
        PackPipelines.TargetImage speculars = PackPipelines.readTarget(12);
        if (stages == null || normals == null || speculars == null) {
            check.accept("PBR maps: colortex5, 11 and 12 read back", false);
            return;
        }
        float[] st = stages.data();
        int terrain = 0, mapped = 0, plain = 0, pig = 0, pigMapped = 0;
        for (int i = 0; i + 3 < st.length; i += 4) {
            int n = abgr(normals.data(), i);
            int s = abgr(speculars.data(), i);
            int stage = Math.round(st[i]);
            if (st[i + 1] == 1.0F && stage >= 8 && stage <= 10) {
                terrain++;
                mapped += n == TEST_NORMAL && s == TEST_SPECULAR ? 1 : 0;
                plain += n == PbrTextures.DEFAULT_NORMAL && s == PbrTextures.DEFAULT_SPECULAR ? 1 : 0;
            } else if (st[i + 1] == 5.0F && st[i + 2] == 50001.0F) {
                pig++;
                pigMapped += n == TEST_NORMAL && s == TEST_SPECULAR ? 1 : 0;
            }
        }
        check.accept("PBR maps: terrain reads its sprite's normal and specular map, or the defaults without one (" + mapped + " and "
                + plain + " of " + terrain + " pixels)", mapped > 1000 && mapped + plain >= terrain * 999L / 1000);
        check.accept("PBR maps: the pig reads pig_n.png and pig_s.png (" + pigMapped + " of " + pig + " pixels)",
                pig > 100 && pigMapped == pig);

        var atlas = minecraft.getModelManager().getAtlas(net.minecraft.client.renderer.texture.TextureAtlas.LOCATION_BLOCKS);
        var water = atlas.getSprite(ResourceLocation.withDefaultNamespace("block/water_still"));
        int texture = PbrTextures.of(atlas.getId()).normal();
        int got = 0;
        if (texture != 0) {
            int bound = org.lwjgl.opengl.GL11C.glGetInteger(org.lwjgl.opengl.GL11C.GL_TEXTURE_BINDING_2D);
            com.mojang.blaze3d.platform.GlStateManager._bindTexture(texture);
            int width = org.lwjgl.opengl.GL11C.glGetTexLevelParameteri(org.lwjgl.opengl.GL11C.GL_TEXTURE_2D, 0,
                    org.lwjgl.opengl.GL11C.GL_TEXTURE_WIDTH);
            int height = org.lwjgl.opengl.GL11C.glGetTexLevelParameteri(org.lwjgl.opengl.GL11C.GL_TEXTURE_2D, 0,
                    org.lwjgl.opengl.GL11C.GL_TEXTURE_HEIGHT);
            try (NativeImage image = new NativeImage(width, height, false)) {
                image.downloadTexture(0, false);
                got = image.getPixelRGBA(water.getX() + 3, water.getY() + 3);
            }
            com.mojang.blaze3d.platform.GlStateManager._bindTexture(bound);
        }
        int atlasTicks = PbrTextures.ticksForTest(atlas);
        int expected = atlasTicks / 3 % 2 == 0 ? TEST_FRAME_0 : TEST_FRAME_1;
        check.accept(String.format(Locale.ROOT, "PBR maps: an animated map is in step with the atlas (tick %d: %08X, expected %08X)",
                atlasTicks, got, expected), got == expected);
    }

    private static int abgr(float[] data, int i) {
        return Math.round(data[i + 3] * 255.0F) << 24 | Math.round(data[i + 2] * 255.0F) << 16
                | Math.round(data[i + 1] * 255.0F) << 8 | Math.round(data[i] * 255.0F);
    }

    private static int[] scale(float[] v) {
        int[] out = new int[v.length];
        for (int i = 0; i < v.length; i++) {
            out[i] = Math.round(v[i] * 255.0F);
        }
        return out;
    }

    /** IP.6: {@code %tag} entries of block.properties, in the table the mesher reads. */
    private void verifyBlockTags() {
        var axis = net.minecraft.world.level.block.RotatedPillarBlock.AXIS;
        var oak = net.minecraft.world.level.block.Blocks.OAK_LOG.defaultBlockState();
        int[] ids = {
                tagId(net.minecraft.world.level.block.Blocks.PODZOL.defaultBlockState()),
                tagId(net.minecraft.world.level.block.Blocks.GRASS_BLOCK.defaultBlockState()),
                tagId(oak.setValue(axis, net.minecraft.core.Direction.Axis.Y)),
                tagId(oak.setValue(axis, net.minecraft.core.Direction.Axis.X)),
                tagId(net.minecraft.world.level.block.Blocks.BIRCH_LOG.defaultBlockState()),
                tagId(net.minecraft.world.level.block.Blocks.STONE.defaultBlockState())};
        int none = com.NiceMan9018.AetherionCore.aetherion_core.gpu.vertex.TerrainFormat.NO_PACK_ID;
        int[] expected = {9000, 10001, 10007, 10006, 10006, none};
        check.accept("block tags: podzol, grass, oak log upright and lying, birch log, stone get "
                + java.util.Arrays.toString(ids) + " (expected " + java.util.Arrays.toString(expected) + ")",
                java.util.Arrays.equals(ids, expected));
    }

    private static int tagId(net.minecraft.world.level.block.state.BlockState state) {
        return com.NiceMan9018.AetherionCore.aetherion_core.material.MaterialTable.idOf(state);
    }

    private void verifyGbuffers(Minecraft minecraft) {
        check.accept("gbuffers: pipeline active and routing (" + PackPipelines.describe() + ")",
                PackPipelines.isActive() && PackPipelines.routing());
        TerrainRenderer terrain = TerrainRenderer.primary();
        check.accept("gbuffers: Aetherion terrain draws under the pack with the extended vertex ("
                        + (terrain == null ? "no renderer" : terrain.stats.regionDraws + " region draws") + ")",
                terrain != null && terrain.extendedVertices() && terrain.stats.regionDraws > 0);
        List<String> failures = PackPipelines.geometryFailures();
        check.accept("gbuffers: geometry programs compiled, none failed (" + PackPipelines.geometryCompiled() + ", "
                + failures + ")", PackPipelines.geometryCompiled() > 0 && failures.isEmpty());
        check.accept("gbuffers: no OpenGL errors (" + PackPipelines.glErrors + ")", PackPipelines.glErrors == 0);

        // Low in the corner is nothing but grass: further up the glowstone of this test shows between the blades.
        float[] ground = PackPipelines.readTargetPixel(5, 0.04F, 0.93F);
        float[] sky = PackPipelines.readTargetPixel(5, 0.08F, 0.08F);
        if (ground == null || sky == null) {
            check.accept("gbuffers: colortex5 allocated", false);
            return;
        }
        int groundStage = Math.round(ground[0]);
        check.accept(String.format(Locale.ROOT, "gbuffers: ground drawn by gbuffers_terrain (stage %.0f, marker %.0f; expected 8-10, 1)",
                ground[0], ground[1]), ground[1] == 1.0F && groundStage >= 8 && groundStage <= 10);
        // 4b.5b: block.properties maps the grass and dirt there to 10001; the vertex check passed.
        check.accept(String.format(Locale.ROOT, "gbuffers: ground mc_Entity from block.properties (%.2f; expected 10001)",
                ground[2]), Math.abs(ground[2] - 10001.0F) < 0.01F);
        check.accept(String.format(Locale.ROOT, "gbuffers: extended vertex normal, tangent and mid UV (%.2f; expected 1)",
                ground[3]), ground[3] > 0.99F);
        verifyBlockTags();
        // Water: no gbuffers_water, so gbuffers_terrain at the translucent stage; water is not listed: -1.
        float[] water = findStage(17, 0.78F, 0.95F, 0.56F, 0.62F);
        if (water == null) {
            check.accept("gbuffers: water (translucent stage) found in the river on the right", false);
            return;
        }
        check.accept(String.format(Locale.ROOT, "gbuffers: unlisted water gets mc_Entity -1 (stage %.0f, marker %.0f, id %.2f, check %.2f;"
                        + " expected 17, 1, -1, 1)", water[0], water[1], water[2], water[3]),
                Math.round(water[0]) == 17 && water[1] == 1.0F && Math.abs(water[2] + 1.0F) < 0.01F && water[3] > 0.99F);
        check.accept(String.format(Locale.ROOT, "gbuffers: sky drawn by gbuffers_skybasic (stage %.0f, marker %.0f; expected 1, 2)",
                sky[0], sky[1]), sky[1] == 2.0F && Math.round(sky[0]) == 1);

        // 4b.5c: ids of what vanilla draws, from entity/item/block.properties (colortex5 markers).
        PackPipelines.TargetImage image = PackPipelines.readTarget(5);
        if (image == null) {
            check.accept("gbuffers: colortex5 read back", false);
        } else {
            check.accept("gbuffers: pig drawn by gbuffers_entities with entityId 50001 (entity.properties)",
                    image.any((stage, marker, id, item) -> marker == 5.0F && id == 50001.0F));
            PackPipelines.TargetImage items = PackPipelines.readTarget(6);
            check.accept("gbuffers: diamond item with currentRenderedItemId 40001 (item.properties; exact through"
                            + " blend.gbuffers_entities.colortex6=off)",
                    items != null && items.any((item, ref, unused, alpha) -> item == 40001.0F));
            int box = 0;
            for (int i = 0; i < image.data().length; i += 4) {
                box += image.data()[i + 1] == 5.0F && image.data()[i + 2] == 50004.0F ? 1 : 0;
            }
            check.accept("gbuffers: the box behind floating text is drawn, though it has no texture coordinates (" + box
                    + " pixels)", box > 50);
            if (items != null && items.data().length == image.data().length) {
                int mob = 0;
                int noItem = 0;
                for (int i = 0; i < image.data().length; i += 4) {
                    if (image.data()[i + 1] == 5.0F && image.data()[i + 2] == 50001.0F) {
                        mob++;
                        noItem += items.data()[i] == 0.0F ? 1 : 0;
                    }
                }
                check.accept("gbuffers: a mob is drawn with currentRenderedItemId 0, no item (" + noItem + " of " + mob
                        + " pixels)", mob > 100 && noItem == mob);
                // mc_midTexCoord on vanilla's quads: each pig pixel lies within half a face of its quad's centre
                // (its body's faces are 8-10 x 16 texels of its 64x32 texture: 0.26 at the corners); the
                // old constant 0 would put it as far as the uv from (0, 0), mostly much further.
                float[] ids = image.data();
                float[] mids = items.data();
                int pig = 0;
                int near = 0;
                int nearZero = 0;
                int tangents = 0;
                double sum = 0.0;
                float max = 0.0F;
                for (int i = 0; i + 3 < ids.length; i += 4) {
                    if (ids[i + 1] == 5.0F && ids[i + 2] == 50001.0F) {
                        pig++;
                        tangents += ids[i + 3] == 1.0F ? 1 : 0;
                        sum += mids[i + 2];
                        max = Math.max(max, mids[i + 2]);
                        if (mids[i + 2] <= 0.27F) {
                            near++;
                        }
                        if (mids[i + 3] <= 0.27F) {
                            nearZero++;
                        }
                    }
                }
                double mean = pig == 0 ? 0.0 : sum / pig;
                check.accept(String.format(Locale.ROOT, "gbuffers: mc_midTexCoord on the pig's quads (%d of %d pixels within 0.27 of"
                                + " their quad's centre, mean %.3f, max %.3f; with the old constant 0, %d would be; %d draws got centres)",
                                near, pig, mean, max, nearZero,
                                com.NiceMan9018.AetherionCore.aetherion_core.shader.geometry.MidTexCoords.drawsWithMidTexCoords),
                        pig > 100 && near == pig && mean < 0.12 && nearZero < pig / 2);
                // The old constant (+X, 1) is right on few of its faces. Edge pixels may measure badly.
                check.accept("gbuffers: at_tangent on the pig's quads follows their texture (" + tangents + " of " + pig + " pixels)",
                        pig > 100 && tangents > pig * 0.97);
            }
            check.accept("gbuffers: alphaTest.gbuffers_entities=GREATER 0.25 reaches alphaTestRef",
                    items != null && items.any((item, ref, unused, alpha) -> item == 40001.0F && ref == 0.25F));
            check.accept("gbuffers: chest drawn by gbuffers_block with blockEntityId 10002 (block.properties)",
                    image.any((stage, marker, id, item) -> marker == 6.0F && id == 10002.0F && Math.round(stage) == 12));
        }

        verifyShadows(image);
        verifyPortalWorld(image);
        verifyIrisFeatures(image);

        NativeImage packed = Screenshot.takeScreenshot(minecraft.getMainRenderTarget());
        Screenshot.grab(minecraft.gameDirectory, "aetherion_gbuffers.png", minecraft.getMainRenderTarget(), m -> {
        });
        int w = packed.getWidth();
        int h = packed.getHeight();
        // The test programs skip vanilla's fog and the pack's own lighting, so only roughly equal.
        double groundDiff = meanDifference(baseline, packed, w * 3 / 100, h * 60 / 100, w * 12 / 100, h * 90 / 100, false);
        check.accept(String.format(Locale.ROOT, "gbuffers: colortex0 reaches the screen and looks like the world (mean difference %.1f)",
                groundDiff), groundDiff < 40.0);
        packed.close();
    }

    /**
     * IP.1: Iris feature flags and per-vertex data, from colortex14 = (mc_Entity.y, at_midBlock.w,
     * flags seen, 1) beside colortex5 = (stage, marker, mc_Entity.x, check). Water (the river
     * on the right) gets {@code mc_Entity.y} 1 and the ground 0; the unlisted glowstone in the ground (id -1) carries emission 15 and the
     * grass 0; the programs see the listed BLOCK_EMISSION_ATTRIBUTE flag and not the supported but
     * unlisted ENTITY_TRANSLUCENT (as with Iris).
     */
    private void verifyIrisFeatures(@Nullable PackPipelines.TargetImage markers) {
        PackPipelines.TargetImage features = PackPipelines.readTarget(14);
        if (markers == null || features == null || features.data().length != markers.data().length) {
            check.accept("iris features: colortex14 read back", false);
            return;
        }
        float[] m = markers.data();
        float[] f = features.data();
        java.util.Map<String, Integer> wrong = new java.util.HashMap<>();
        int water = 0, waterFluid = 0, ground = 0, groundClean = 0, glow = 0, glow15 = 0, terrain = 0, flagsRight = 0;
        for (int i = 0; i + 3 < m.length; i += 4) {
            if (m[i + 1] != 1.0F) {
                continue; // not gbuffers_terrain
            }
            terrain++;
            // Varyings are interpolated: constants arrive within a rounding error.
            if (Math.abs(f[i + 2] - 1.0F) < 0.01F) {
                flagsRight++;
            } else {
                wrong.merge(String.format(Locale.ROOT, "stage %d id %.0f x %.1f -> (%.2f, %.2f, %.2f, %.2f)", Math.round(m[i]), m[i + 2],
                        (float) ((i / 4) % markers.width()) / markers.width(), f[i], f[i + 1], f[i + 2], f[i + 3]), 1, Integer::sum);
            }
            int stage = Math.round(m[i]);
            float x = (float) ((i / 4) % markers.width()) / markers.width();
            float y = 1.0F - (float) ((i / 4) / markers.width()) / markers.height(); // from the top, as findStage
            // The river band on the right (findStage's box); the stained glass ahead is translucent and unlisted too.
            if (stage == 17 && Math.abs(m[i + 2] + 1.0F) < 0.01F && x >= 0.78F && x <= 0.95F && y >= 0.56F && y <= 0.62F) {
                water++;
                if (Math.abs(f[i] - 1.0F) < 0.01F) {
                    waterFluid++;
                }
            } else if (stage >= 8 && stage <= 10 && Math.abs(m[i + 2] - 10001.0F) < 0.01F) {
                ground++;
                if (Math.abs(f[i]) < 0.01F && Math.abs(f[i + 1]) < 0.01F) {
                    groundClean++;
                }
            } else if (stage >= 8 && stage <= 10 && Math.abs(m[i + 2] + 1.0F) < 0.01F) {
                glow++; // unlisted solid blocks in view: the glowstone (and any other unlisted block)
                if (Math.abs(f[i + 1] - 15.0F) < 0.05F && Math.abs(f[i]) < 0.01F) {
                    glow15++;
                }
            }
        }
        wrong.entrySet().stream().sorted((p, q) -> q.getValue() - p.getValue()).limit(12)
                .forEach(e -> LOGGER.info("[Aetherion self-test] iris features: unexpected colortex14 {} x{}", e.getKey(), e.getValue()));
        check.accept(String.format(Locale.ROOT, "iris features: water vertices carry mc_Entity.y = 1 (%d of %d pixels)",
                waterFluid, water), water > 20 && waterFluid == water);
        check.accept(String.format(Locale.ROOT, "iris features: ground has mc_Entity.y = 0 and at_midBlock.w = 0 (%d of %d pixels)",
                groundClean, ground), ground > 1000 && groundClean == ground);
        check.accept(String.format(Locale.ROOT, "iris features: the unlisted glowstone carries at_midBlock.w = 15 (%d pixels; %d unlisted solid)",
                glow15, glow), glow15 > 20);
        check.accept(String.format(Locale.ROOT, "iris features: terrain programs see IRIS_FEATURE_BLOCK_EMISSION_ATTRIBUTE (listed) and not"
                        + " IRIS_FEATURE_ENTITY_TRANSLUCENT (supported, unlisted) (%d of %d pixels)", flagsRight, terrain),
                terrain > 1000 && flagsRight == terrain);
    }

    /**
     * 8.2: Internal Render Scale under a pack. At 0.50× the pack's targets (viewWidth) are half the
     * window while the real framebuffer keeps its size, the level pass goes through the scaled target,
     * no GL error appears, and the picture is the same scene, softer (less contrast between neighbouring
     * pixels). Back at 1.00× the targets are full size again and the scaled framebuffer is freed.
     * Returns true when done.
     */
    private boolean scaleStep(Minecraft minecraft, int ticks) {
        var main = minecraft.getMainRenderTarget();
        if (ticks == 5) {
            viewWidthFull = PackPipelines.values().viewWidth;
            scaleFull = Screenshot.takeScreenshot(main);
            framesScaledAt = com.NiceMan9018.AetherionCore.aetherion_core.shader.pipeline.RenderScale.framesScaled;
            glErrorsAt = PackPipelines.glErrors;
            AetherionConfig.setShaderRenderScale(50);
        } else if (ticks == 15) {
            int view = PackPipelines.values().viewWidth;
            int[] size = com.NiceMan9018.AetherionCore.aetherion_core.shader.pipeline.RenderScale.size();
            int frames = com.NiceMan9018.AetherionCore.aetherion_core.shader.pipeline.RenderScale.framesScaled - framesScaledAt;
            int expected = Math.round(main.width * 0.5F);
            NativeImage half = Screenshot.takeScreenshot(main);
            double meanDiff = meanDifference(scaleFull, half);
            double edgesFull = edgeEnergy(scaleFull);
            double edgesHalf = edgeEnergy(half);
            saveImage(minecraft, scaleFull, "aetherion_scale_100.png");
            saveImage(minecraft, half, "aetherion_scale_50.png");
            check.accept(String.format(Locale.ROOT, "render scale: at 0.50× the pack draws at %d px wide (expected %d, full %d, window %d;"
                            + " %d scaled frames, %d redirects, target %s, pack targets %d)", view, expected, viewWidthFull,
                            main.width, frames, com.NiceMan9018.AetherionCore.aetherion_core.shader.pipeline.RenderScale.redirects,
                            size == null ? "none" : size[0] + "x" + size[1], PackPipelines.targetWidth()),
                    view == expected && size != null && size[0] == expected && viewWidthFull == main.width && frames >= 5);
            check.accept(String.format(Locale.ROOT, "render scale: the stretched picture is the same scene, softer (mean difference"
                            + " %.1f of 255, neighbour contrast %.2f -> %.2f), no GL errors (%d new)", meanDiff, edgesFull, edgesHalf,
                            PackPipelines.glErrors - glErrorsAt),
                    meanDiff < 20.0 && edgesHalf < edgesFull && PackPipelines.glErrors == glErrorsAt);
            half.close();
            scaleFull.close();
            scaleFull = null;
            AetherionConfig.setShaderRenderScale(savedRenderScale);
        } else if (ticks == 22) {
            int view = PackPipelines.values().viewWidth;
            check.accept(String.format(Locale.ROOT, "render scale: back at %d %% the pack draws at full size (%d of %d) and the"
                            + " scaled framebuffer is freed", savedRenderScale, view, main.width),
                    savedRenderScale < 100 || view == main.width
                            && com.NiceMan9018.AetherionCore.aetherion_core.shader.pipeline.RenderScale.size() == null);
            savedRenderScale = -1;
            return true;
        }
        return false;
    }

    /**
     * The user's report (2026-12-18): under Complementary, sign text sat on solid boxes of its colour
     * and villager faces were black. Vanilla's text and entity cutout shaders discard texels below
     * alpha 0.1; Complementary's gbuffers_entities/gbuffers_block (and now this test pack's) do not,
     * and leave it to the loader. A sign with black text and a villager face the camera; in the
     * projected text area and face, dark pixels are counted with the injected alpha test, then with
     * it forced off (negative control: the transparent glyph cells and the hat layer's transparent
     * texels then draw black). Returns true when done.
     */
    private boolean alphaStep(Minecraft minecraft, int ticks) {
        double yaw = Math.toRadians(pinnedYaw);
        Vec3 forward = new Vec3(-Math.sin(yaw), 0.0, Math.cos(yaw));
        Vec3 left = new Vec3(Math.cos(yaw), 0.0, Math.sin(yaw));
        if (ticks == 1) {
            MinecraftServer server = minecraft.getSingleplayerServer();
            if (server == null || pinnedPos == null) {
                return true;
            }
            ResourceKey<Level> dimension = minecraft.level.dimension();
            Vec3 feet = pinnedPos;
            float facing = pinnedYaw + 180.0F;
            server.execute(() -> {
                ServerLevel level = server.getLevel(dimension);
                if (level == null) {
                    return;
                }
                // Left of centre, in front of the portal (2 blocks ahead) and clear of the glass (right).
                BlockPos sign = BlockPos.containing(surface(level, feet.add(forward.scale(1.4)).add(left.scale(0.7))));
                alphaSignReplaced = level.getBlockState(sign);
                alphaSignPos = sign;
                level.setBlock(sign, Blocks.OAK_SIGN.defaultBlockState().setValue(StandingSignBlock.ROTATION,
                        RotationSegment.convertToSegment(facing)), 3);
                if (level.getBlockEntity(sign) instanceof SignBlockEntity entity) {
                    SignText text = new SignText();
                    for (int line = 0; line < 4; line++) {
                        text = text.setMessage(line, Component.literal("oooooooooooo"));
                    }
                    entity.setText(text, true);
                    entity.setChanged();
                    level.sendBlockUpdated(sign, level.getBlockState(sign), level.getBlockState(sign), 3);
                }
                Vec3 at = feet.add(forward.scale(1.6)).add(left.scale(-1.3));
                Villager villager = EntityType.VILLAGER.create(level);
                if (villager != null) {
                    Vec3 ground = surface(level, at);
                    villager.moveTo(at.x, ground.y, at.z, facing, 0.0F);
                    villager.setYHeadRot(facing);
                    villager.setYBodyRot(facing);
                    villager.setNoAi(true);
                    villager.setSilent(true);
                    level.addFreshEntity(villager);
                    alphaVillager = villager;
                }
            });
        } else if (ticks == 40) {
            alphaOn = Screenshot.takeScreenshot(minecraft.getMainRenderTarget());
            PackPipelines.alphaTestOffForTest = true;
        } else if (ticks == 44) {
            NativeImage off = Screenshot.takeScreenshot(minecraft.getMainRenderTarget());
            PackPipelines.alphaTestOffForTest = false;
            saveImage(minecraft, alphaOn, "aetherion_alpha_on.png");
            saveImage(minecraft, off, "aetherion_alpha_off.png");
            check.accept("alpha test: injected into every program of the pack (without: "
                    + PackPipelines.programsWithoutAlphaTest() + ")", PackPipelines.programsWithoutAlphaTest().isEmpty());
            BlockPos sign = alphaSignPos;
            Entity villager = minecraft.level == null || alphaVillager == null ? null
                    : minecraft.level.getEntity(alphaVillager.getId());
            if (sign != null) {
                Vec3 center = new Vec3(sign.getX() + 0.5, sign.getY() + 0.78, sign.getZ() + 0.5);
                int[] box = screenBox(minecraft, center, 0.25, 0.06, alphaOn);
                double on = darkFraction(alphaOn, box);
                double offDark = darkFraction(off, box);
                check.accept(String.format(Locale.ROOT, "alpha test: sign text draws its glyphs only (dark pixels in the text"
                                + " area %.2f; %.2f with the test off, where the glyph cells fill in; box %s)", on, offDark,
                                java.util.Arrays.toString(box)),
                        box != null && on > 0.03 && offDark > 0.6 && on < offDark * 0.6);
            } else {
                check.accept("alpha test: the sign was placed", false);
            }
            if (villager != null) {
                Vec3 face = villager.position().add(0.0, 1.70, 0.0).subtract(forward.scale(0.234));
                int[] box = screenBox(minecraft, face, 0.15, 0.15, alphaOn);
                double on = darkFraction(alphaOn, box);
                double offDark = darkFraction(off, box);
                check.accept(String.format(Locale.ROOT, "alpha test: the villager's hat layer leaves its face visible (dark"
                                + " pixels on the face %.2f; %.2f with the test off, where the hat's transparent texels draw"
                                + " black; box %s)", on, offDark, java.util.Arrays.toString(box)),
                        box != null && on < 0.3 && offDark > 0.6);
            } else {
                check.accept("alpha test: the villager was placed", false);
            }
            alphaOn.close();
            alphaOn = null;
            off.close();
            removeAlphaProps(minecraft);
        } else if (ticks >= 48) {
            return true;
        }
        return false;
    }

    /**
     * The screen pixels (x0, y0, x1, y1) of a rectangle facing the pinned camera: {@code halfWidth}
     * along the camera's right, {@code halfHeight} up, around {@code center}. Null when behind or off-screen.
     */
    @javax.annotation.Nullable
    private int[] screenBox(Minecraft minecraft, Vec3 center, double halfWidth, double halfHeight, NativeImage image) {
        double yaw = Math.toRadians(pinnedYaw);
        Vec3 forward = new Vec3(-Math.sin(yaw), 0.0, Math.cos(yaw));
        Vec3 right = new Vec3(-Math.cos(yaw), 0.0, -Math.sin(yaw));
        Vec3 eye = pinnedPos.add(0.0, minecraft.player.getEyeHeight(), 0.0);
        Vec3 d = center.subtract(eye);
        double depth = d.dot(forward);
        if (depth < 0.1) {
            return null;
        }
        double tan = Math.tan(Math.toRadians(minecraft.options.fov().get()) / 2.0);
        double aspect = (double) image.getWidth() / image.getHeight();
        double cx = (d.dot(right) / (depth * tan * aspect) + 1.0) / 2.0 * image.getWidth();
        double cy = (1.0 - d.y / (depth * tan)) / 2.0 * image.getHeight();
        double hw = halfWidth / (depth * tan * aspect) / 2.0 * image.getWidth();
        double hh = halfHeight / (depth * tan) / 2.0 * image.getHeight();
        int x0 = (int) Math.round(cx - hw);
        int y0 = (int) Math.round(cy - hh);
        int x1 = (int) Math.round(cx + hw);
        int y1 = (int) Math.round(cy + hh);
        if (x0 < 0 || y0 < 0 || x1 > image.getWidth() || y1 > image.getHeight() || x1 - x0 < 4 || y1 - y0 < 4) {
            return null;
        }
        return new int[]{x0, y0, x1, y1};
    }

    /** The share of pixels in a box darker than luminance 40 (black text, the hat's black texels). */
    private static double darkFraction(NativeImage image, @javax.annotation.Nullable int[] box) {
        if (box == null) {
            return 0.0;
        }
        int dark = 0;
        int all = 0;
        for (int y = box[1]; y < box[3]; y++) {
            for (int x = box[0]; x < box[2]; x++) {
                all++;
                if (luminance(image.getPixelRGBA(x, y)) < 40) {
                    dark++;
                }
            }
        }
        return all == 0 ? 0.0 : (double) dark / all;
    }

    private void removeAlphaProps(Minecraft minecraft) {
        MinecraftServer server = minecraft.getSingleplayerServer();
        BlockPos sign = alphaSignPos;
        BlockState before = alphaSignReplaced;
        Entity villager = alphaVillager;
        alphaSignPos = null;
        alphaSignReplaced = null;
        alphaVillager = null;
        PackPipelines.alphaTestOffForTest = false;
        if (server == null || minecraft.level == null) {
            return;
        }
        ResourceKey<Level> dimension = minecraft.level.dimension();
        server.execute(() -> {
            if (villager != null) {
                villager.discard();
            }
            ServerLevel level = server.getLevel(dimension);
            if (level != null && sign != null && before != null) {
                level.removeBlockEntity(sign);
                level.setBlock(sign, before, 3);
            }
        });
    }

    /** Mean absolute RGB difference, 0..255. */
    static double meanDifference(NativeImage a, NativeImage b) {
        long sum = 0;
        int w = Math.min(a.getWidth(), b.getWidth());
        int h = Math.min(a.getHeight(), b.getHeight());
        for (int y = 0; y < h; y += 2) {
            for (int x = 0; x < w; x += 2) {
                int p = a.getPixelRGBA(x, y);
                int q = b.getPixelRGBA(x, y);
                for (int shift = 0; shift < 24; shift += 8) {
                    sum += Math.abs((p >> shift & 0xFF) - (q >> shift & 0xFF));
                }
            }
        }
        return sum / (3.0 * ((w + 1) / 2) * ((h + 1) / 2));
    }

    /** Mean luminance difference between horizontal neighbours: lower for a softer picture. */
    private static double edgeEnergy(NativeImage image) {
        double sum = 0;
        long count = 0;
        for (int y = 0; y < image.getHeight(); y += 2) {
            int last = luminance(image.getPixelRGBA(0, y));
            for (int x = 1; x < image.getWidth(); x++) {
                int l = luminance(image.getPixelRGBA(x, y));
                sum += Math.abs(l - last);
                last = l;
                count++;
            }
        }
        return sum / Math.max(1, count);
    }

    private static int luminance(int abgr) {
        return ((abgr & 0xFF) * 2 + (abgr >> 8 & 0xFF) * 5 + (abgr >> 16 & 0xFF)) / 8;
    }

    static void saveImage(Minecraft minecraft, NativeImage image, String name) {
        try {
            java.io.File dir = new java.io.File(minecraft.gameDirectory, "screenshots");
            dir.mkdirs();
            image.writeToFile(new java.io.File(dir, name));
        } catch (java.io.IOException e) {
            LOGGER.warn("Could not save {}", name, e);
        }
    }

    private void restoreShadowLimits() {
        if (savedShadowResolution >= 0) {
            AetherionConfig.setShadowResolution(savedShadowResolution);
            AetherionConfig.setShadowDistanceCap(savedShadowDistanceCap);
            savedShadowResolution = -1;
        }
    }

    private void reloadPackForLimits() {
        selectAndAwait(GBUFFERS_PACK_NAME);
    }

    /**
     * The reload started by {@link #reloadPackForLimits} arrived and its pipeline ran a few frames (or the
     * step timed out). Frames count from the new pack's arrival: a load can take longer than 5 frames.
     */
    private boolean packReloaded(int ticks) {
        boolean arrived = newPackRunning(5) && ticks >= 5;
        if (!arrived && ticks > 400) {
            check.accept("gbuffers: the pack reloaded within 400 ticks after changing the shadow limits", false);
            return true;
        }
        return arrived;
    }

    /**
     * 8.1: the pack's own consts (its GLSL), the shadow maps and the shadowDistance uniform agree on
     * the Shaders tab's limits. The test pack declares shadowMapResolution = 1024 and shadowDistance = 64.
     */
    private void verifyShadowLimits(String what, int resolution, float distance) {
        var pack = ShaderPackManager.current();
        var shadow = pack == null ? null : pack.programsFor("minecraft:overworld").resolve("shadow");
        var consts = shadow == null ? java.util.Map.<String, com.NiceMan9018.AetherionCore.aetherion_core.shader.pack.ProgramDirectives.Const>of()
                : shadow.directives().consts();
        String declaredResolution = consts.containsKey("shadowMapResolution") ? consts.get("shadowMapResolution").value() : "?";
        String declaredDistance = consts.containsKey("shadowDistance") ? consts.get("shadowDistance").value() : "?";
        int maps = PackPipelines.shadowResolution();
        float uniform = PackPipelines.values().shadowDistance;
        check.accept(String.format(Locale.ROOT, "gbuffers: shadow limits %s: pack consts %s / %s, shadow maps %d², shadowDistance %.1f",
                        what, declaredResolution, declaredDistance, maps, uniform),
                declaredResolution.equals(Integer.toString(resolution)) && maps == resolution
                        && Math.abs(uniform - distance) < 0.01F && declaredDistance.startsWith(Integer.toString((int) distance)));
    }

    /**
     * 4b.5d: the shadow pass drew Aetherion's terrain into the shadow maps with the pack's shadow
     * program, and gbuffers_terrain reads them back where the shadow matrices say (colortex7).
     */
    private void verifyShadows(@Nullable PackPipelines.TargetImage markers) {
        int[] stats = PackPipelines.shadowStats();
        int resolution = PackPipelines.shadowResolution();
        // 4c.4: camera still, sun pinned: after the meshes settle, the shadow commands are reused.
        int passes = stats[0] - shadowPassesAtSettle;
        int rebuilds = stats[3] - shadowRebuildsAtSettle;
        check.accept(String.format(Locale.ROOT, "gbuffers: shadow commands reused while nothing changes (%d rebuilds in"
                + " the last %d shadow passes)", rebuilds, passes), passes >= 3 && rebuilds <= passes / 3);
        check.accept(String.format(Locale.ROOT, "gbuffers: shadow pass draws Aetherion terrain (%d passes, %d commands,"
                + " %d² map; expected 1024²)", stats[0], stats[1], resolution), stats[0] > 0 && stats[1] > 0 && resolution == 1024);
        PackPipelines.TargetImage depth0 = PackPipelines.readShadow(-1);
        PackPipelines.TargetImage depth1 = PackPipelines.readShadow(-2);
        PackPipelines.TargetImage colors = PackPipelines.readShadow(0);
        if (depth0 == null || depth1 == null || colors == null) {
            check.accept("gbuffers: shadow maps read back", false);
            return;
        }
        int covered = 0;
        int translucentOnly = 0;
        for (int i = 0; i < depth0.data().length; i += 4) {
            if (depth0.data()[i] < 1.0F) {
                covered++;
            }
            if (depth1.data()[i] > depth0.data()[i] + 0.001F) {
                translucentOnly++;
            }
        }
        int texels = depth0.width() * depth0.height();
        check.accept(String.format(Locale.ROOT, "gbuffers: shadowtex0 holds terrain depth (%.0f %% of the map covered)",
                100.0 * covered / texels), covered > texels / 4);
        check.accept("gbuffers: shadowcolor0 holds the shadow program's output with mc_Entity 10001 (block.properties)",
                colors.any((id, marker, b, a) -> marker == 7.0F && id == 10001.0F));
        // 4c.1: shadowEntities=false, shadowPlayer=true (as the real packs): the player is in the map, the pig is not.
        int player = 0;
        int pig = 0;
        java.util.Map<Float, Integer> seenIds = new java.util.TreeMap<>();
        for (int i = 0; i < colors.data().length; i += 4) {
            if (colors.data()[i + 1] == 7.0F) {
                float entity = colors.data()[i + 2];
                player += entity == 50002.0F ? 1 : 0;
                if (entity != -1.0F) {
                    seenIds.merge(entity, 1, Integer::sum);
                }
                pig += entity == 50001.0F ? 1 : 0;
            }
        }
        check.accept(String.format(Locale.ROOT, "gbuffers: shadowPlayer draws the player into the shadow map with entityId"
                + " 50002 (current_player; %d texels, %d entities drawn)", player, stats[2]), player > 10 && stats[2] == 1);
        LOGGER.info("[Aetherion self-test] shadow entity ids seen: {}", seenIds);
        check.accept(String.format(Locale.ROOT, "gbuffers: shadowEntities=false keeps the pig out of the shadow map (%d texels)",
                pig), pig == 0);
        int chest = 0;
        int chestElsewhere = 0;
        int translucentTexels = 0;
        for (int i = 0; i < colors.data().length; i += 4) {
            boolean isChest = colors.data()[i + 3] == 10002.0F;
            chest += colors.data()[i + 1] == 8.0F && isChest ? 1 : 0;
            chestElsewhere += colors.data()[i + 1] != 8.0F && isChest ? 1 : 0;
            translucentTexels += colors.data()[i + 1] == 9.0F ? 1 : 0;
        }
        check.accept(String.format(Locale.ROOT, "gbuffers: shadow_block draws the chest and shadow_water the translucent terrain"
                + " (%d and %d texels; %d of the chest by another program)", chest, translucentTexels, chestElsewhere),
                chest > 10 && translucentTexels > 100 && chestElsewhere == 0);
        check.accept(String.format(Locale.ROOT, "gbuffers: the chest is in the shadow map with blockEntityId 10002 (%d texels, %d"
                + " block entities drawn; shadowBlockEntities defaults to true)", chest, PackPipelines.shadowBlockEntities()),
                chest > 10 && PackPipelines.shadowBlockEntities() > 0);
        check.accept(String.format(Locale.ROOT, "gbuffers: shadowtex1 leaves out translucent terrain (%d texels deeper"
                + " than shadowtex0)", translucentOnly), translucentOnly > 100);

        PackPipelines.TargetImage sampled = PackPipelines.readTarget(7);
        if (sampled == null || markers == null) {
            check.accept("gbuffers: colortex7 read back", false);
            return;
        }
        int ground = 0;
        int groundMatched = 0;
        int groundUnderWater = 0;
        int water = 0;
        int waterBelow = 0;
        float[] m = markers.data();
        float[] v = sampled.data();
        // 4b.6: only the player's world's pixels; the portal world gets no shadow map.
        PackPipelines.TargetImage cameras = PackPipelines.readTarget(8);
        org.joml.Vector3d eye = PackPipelines.values().cameraPosition;
        for (int i = 0; i < m.length && i < v.length; i += 4) {
            if (m[i + 1] != 1.0F || v[i + 2] != 1.0F) {
                continue; // not gbuffers_terrain, or outside the shadow map
            }
            if (cameras != null && !near(cameras.data(), i, eye)) {
                continue;
            }
            int stage = Math.round(m[i]);
            if (stage == 17) {
                water++;
                if (v[i + 1] >= 0.5F) {
                    waterBelow++;
                }
            } else if (stage >= 8 && stage <= 10) {
                ground++;
                if (Math.abs(v[i]) < 1.0F) {
                    groundMatched++;
                }
                if (v[i + 1] >= 0.5F) {
                    groundUnderWater++;
                }
            }
        }
        check.accept(String.format(Locale.ROOT, "gbuffers: terrain finds its own depth in shadowtex0 (%.0f %% of %d pixels"
                        + " within a block; the shadow matrices agree)", ground == 0 ? 0.0 : 100.0 * groundMatched / ground, ground),
                ground > 1000 && groundMatched >= ground * 7 / 10);
        check.accept(String.format(Locale.ROOT, "gbuffers: water is in shadowtex0 but not in shadowtex1 (sampler2DShadow;"
                        + " %.0f %% of %d water pixels)", water == 0 ? 0.0 : 100.0 * waterBelow / water, water),
                water > 100 && waterBelow >= water / 2);
        // With the sun overhead, flat ground matches its depth even at the wrong texel; the river does not.
        // Measured: 0.2 % at the right texel, 1.9 % when 16 blocks off, 5.7 % when mirrored.
        check.accept(String.format(Locale.ROOT, "gbuffers: ground does not find the river above it in the shadow map"
                        + " (%.1f %% of ground pixels; the lookup lands on the right texel)",
                ground == 0 ? 100.0 : 100.0 * groundUnderWater / ground), ground > 0 && groundUnderWater < ground / 100);
    }

    /**
     * 4b.6: the portal world (the Nether) is drawn into the same G-buffer by the pack's programs, inside
     * the portal, with its own uniforms: colortex8 holds the cameraPosition each terrain pixel was drawn with.
     */
    private void verifyPortalWorld(@Nullable PackPipelines.TargetImage markers) {
        com.NiceMan9018.AetherionCore.aetherion_core.world.RenderWorldContext context = null;
        for (var candidate : com.NiceMan9018.AetherionCore.aetherion_core.world.WorldContextManager.get().secondaries()) {
            if (candidate.level().dimension() == target) {
                context = candidate;
            }
        }
        UniformValues portal = context == null ? null : PackPipelines.portalValues(context);
        PackPipelines.TargetImage cameras = PackPipelines.readTarget(8);
        if (portal == null || markers == null || cameras == null) {
            check.accept("gbuffers: portal world drawn with its own uniform values (" + (context != null) + ", "
                    + (portal != null) + ", " + (cameras != null) + ")", false);
            return;
        }
        UniformValues world = PackPipelines.values();
        int w = markers.width();
        int h = markers.height();
        int inside = 0;
        int insideB = 0;
        int outside = 0;
        int outsideA = 0;
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                int i = (y * w + x) * 4;
                if (markers.data()[i + 1] != 1.0F) {
                    continue; // not terrain
                }
                float[] c = cameras.data();
                boolean isB = near(c, i, portal.cameraPosition);
                boolean isA = near(c, i, world.cameraPosition);
                // The portal sits in the middle of the screen (rows from the bottom here).
                boolean inPortal = x > w * 46 / 100 && x < w * 54 / 100 && y > h * 42 / 100 && y < h * 58 / 100;
                boolean farFromPortal = x < w * 25 / 100 || x > w * 75 / 100; // the portal is full height
                boolean glassOfA = isA && Math.round(markers.data()[i]) == 17;
                if (inPortal && !glassOfA) {
                    inside++;
                    insideB += isB ? 1 : 0;
                } else if (farFromPortal) {
                    outside++;
                    outsideA += isA ? 1 : 0;
                }
            }
        }
        check.accept(String.format(Locale.ROOT, "gbuffers: the Nether is drawn by the pack's gbuffers_terrain inside the portal"
                        + " with its own cameraPosition (%d of %d terrain pixels; camera %.1f %.1f %.1f vs the player's %.1f %.1f %.1f)",
                insideB, inside, portal.cameraPosition.x, portal.cameraPosition.y, portal.cameraPosition.z,
                world.cameraPosition.x, world.cameraPosition.y, world.cameraPosition.z),
                inside > 500 && insideB >= inside * 9 / 10 && portal.cameraPosition.distance(world.cameraPosition) > 1.0);
        check.accept(String.format(Locale.ROOT, "gbuffers: terrain away from the portal keeps the player's world's uniforms"
                + " (%d of %d)", outsideA, outside), outside > 1000 && outsideA == outside);
        verifyFlag(markers, cameras, portal, world);
    }

    /**
     * 4b.6b: the dimension flag under a pack that draws geometry. The stencil marks the portal after
     * it is drawn, and the player's translucent glass in front of it writes 0 again. A full-screen
     * pass (composite) finds each pixel's world through the flag and {@code aetherion_world*[8]}; and
     * the portal world's sky pixels hold cleared G-buffer data, not the player's world behind them.
     */
    private void verifyFlag(PackPipelines.TargetImage markers, PackPipelines.TargetImage cameras, UniformValues portal,
                            UniformValues world) {
        int[] flags = PackPipelines.readFlag();
        PackPipelines.TargetImage composite = PackPipelines.readTarget(9);
        if (flags == null || composite == null) {
            check.accept("gbuffers: flag and colortex9 read back", false);
            return;
        }
        int w = markers.width();
        int h = markers.height();
        int box = 0, boxFlagged = 0, away = 0, awayZero = 0, glass = 0, glassZero = 0, flaggedA = 0;
        int lookups = 0, lookupsRight = 0;
        float[] m = markers.data();
        float[] c = cameras.data();
        float[] k = composite.data();
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                int p = y * w + x;
                int i = p * 4;
                int flag = flags[p];
                boolean inPortal = x > w * 46 / 100 && x < w * 54 / 100 && y > h * 42 / 100 && y < h * 58 / 100;
                boolean farFromPortal = x < w * 25 / 100 || x > w * 75 / 100;
                boolean overPortal = x > w * 32 / 100 && x < w * 68 / 100;
                boolean isA = near(c, i, world.cameraPosition);
                boolean glassOfA = isA && m[i + 1] == 1.0F && Math.round(m[i]) == 17;
                if (inPortal && !glassOfA) {
                    box++;
                    boxFlagged += flag == 1 ? 1 : 0;
                } else if (farFromPortal) {
                    away++;
                    awayZero += flag == 0 ? 1 : 0;
                }
                if (overPortal && m[i + 1] == 1.0F && Math.round(m[i]) == 17 && isA) {
                    glass++; // the player's translucent terrain over the portal
                    glassZero += flag == 0 ? 1 : 0;
                }
                if (flag == 1 && isA) {
                    flaggedA++;
                }
                if (inPortal || farFromPortal) {
                    lookups++;
                    org.joml.Vector3d expected = flag == 1 ? portal.cameraPosition : world.cameraPosition;
                    if (Math.round(k[i + 3]) == flag && near(k, i, expected)) {
                        lookupsRight++;
                    }
                }
            }
        }
        check.accept(String.format(Locale.ROOT, "gbuffers: dimension flag 1 inside the portal (%d of %d) and 0 away from it"
                + " (%d of %d)", boxFlagged, box, awayZero, away), box > 0 && boxFlagged == box && away > 0 && awayZero == away);
        check.accept(String.format(Locale.ROOT, "gbuffers: the player's glass in front of the portal writes flag 0 (%d of %d pixels)",
                glassZero, glass), glass > 100 && glassZero == glass);
        check.accept(String.format(Locale.ROOT, "gbuffers: composite finds each pixel's world with the flag and"
                + " aetherion_worldCameraPosition[8] (%d of %d)", lookupsRight, lookups), lookups > 0 && lookupsRight == lookups);
        check.accept(String.format(Locale.ROOT, "gbuffers: no pixel flagged as the portal world carries the player's world's"
                + " G-buffer data (%d; the sky pixels are cleared)", flaggedA), flaggedA == 0);
    }

    /**
     * The user's report (2026-12-17): geometry memory after turning a pack off, and a foreground column
     * gone. Off again, the renderer's used bytes return to the no-pack baseline, the pack's renderer
     * (36-byte vertices, so about 1.8x the bytes) has given its arena back, and the sections around the
     * camera are all drawn.
     */
    /** Every visible section of the player's terrain built and nothing queued (geometry can be compared). */
    private static boolean settled(@Nullable TerrainRenderer terrain) {
        return terrain != null && terrain.stats.visible > 0 && terrain.unbuiltVisible() == 0 && terrain.pendingBuilds() == 0;
    }

    private void verifyGeometryAfterToggle(@Nullable TerrainRenderer primary) {
        if (primary == null || baseGeometry <= 0L) {
            check.accept("terrain: geometry baseline taken before the pack (" + baseGeometry + ")", false);
            return;
        }
        long used = primary.arenaUsedBytes();
        double back = used / (double) baseGeometry;
        // Both values with the player's terrain settled (every visible section built, nothing queued, for
        // 20 ticks): the baseline used to be read as soon as nothing was queued, sometimes before the last
        // visible sections were, and came out up to 3 % low (2026-12-18).
        check.accept(String.format(Locale.ROOT, "terrain: geometry back to the no-pack baseline after pack on/off"
                        + " (%.1f MiB vs %.1f MiB, x%.3f; baseline settled: %s)", used / 1048576.0, baseGeometry / 1048576.0, back,
                        baselineSettled), baselineSettled && Math.abs(back - 1.0) < 0.03);
        if (packGeometry > 0L) {
            double ratio = packGeometry / (double) baseGeometry;
            check.accept(String.format(Locale.ROOT, "terrain: the pack's extended vertices explain its geometry"
                    + " (%.1f MiB = x%.2f the no-pack bytes; 36/20 = x1.80)", packGeometry / 1048576.0, ratio),
                    ratio > 1.7 && ratio < 1.9);
            check.accept(String.format(Locale.ROOT, "terrain: meshes in sections the camera cannot reach: %.1f %% of the vertices"
                    + " without the pack, %.1f %% with it (below 5)", baseUnreachable * 100, packUnreachable * 100),
                    baseUnreachable < 0.05 && packUnreachable < 0.05);
        }
        int arenas = com.NiceMan9018.AetherionCore.aetherion_core.gpu.buffer.DeviceArena.liveArenas();
        long live = com.NiceMan9018.AetherionCore.aetherion_core.gpu.buffer.DeviceArena.liveBytes();
        check.accept(String.format(Locale.ROOT, "terrain: the pack's renderers gave their memory back (%d arenas, %.1f MiB;"
                        + " before the pack %d, %.1f MiB)", arenas, live / 1048576.0, baseArenas, baseLiveBytes / 1048576.0),
                arenas == baseArenas && live <= baseLiveBytes * 3 / 2);
        int missing = primary.missingForeground();
        check.accept("terrain: no foreground section missing after pack on/off (" + missing + ")", missing == 0);
    }

    private boolean savedBobView = true;

    /** Fields vanilla's {@code bobView} reads, as if the player were walking; the player stays pinned. */
    private static void walkInPlace(net.minecraft.client.player.LocalPlayer player) {
        player.walkDistO = player.walkDist;
        player.walkDist += 0.35F;
        player.oBob = 0.1F;
        player.bob = 0.1F;
    }

    /**
     * The user's report (2026-12-17): reflections surged while walking. Vanilla puts the walking bob in
     * the projection; packs rebuild positions with {@code gbufferProjectionInverse} and expect a plain
     * perspective. With a pack the bob must be in {@code gbufferModelView}, and {@code gbufferProjection}
     * must have no rotation or offset terms, while the player is mid-stride.
     */
    private void verifyBobInModelView() {
        UniformValues v = PackPipelines.values();
        org.joml.Matrix4f p = v.projection;
        double offPerspective = Math.abs(p.m01()) + Math.abs(p.m02()) + Math.abs(p.m03()) + Math.abs(p.m10())
                + Math.abs(p.m12()) + Math.abs(p.m13()) + Math.abs(p.m20()) + Math.abs(p.m21()) + Math.abs(p.m30())
                + Math.abs(p.m31()) + Math.abs(p.m33());
        org.joml.Matrix4f bob = com.NiceMan9018.AetherionCore.aetherion_core.shader.pipeline.ViewBob.bob;
        double bobSize = Math.abs(bob.m30()) + Math.abs(bob.m31()) + Math.abs(bob.m01()) + Math.abs(bob.m10());
        check.accept(String.format(Locale.ROOT, "bobbing: mid-stride, the bob is in gbufferModelView (bob terms %.4f) and"
                        + " gbufferProjection is a plain perspective (off terms %.2e)", bobSize, offPerspective),
                com.NiceMan9018.AetherionCore.aetherion_core.shader.pipeline.ViewBob.moved && bobSize > 1.0e-3
                        && offPerspective < 1.0e-5);
        org.joml.Matrix4f inverse = new org.joml.Matrix4f(v.modelView).mul(v.modelViewInverse);
        org.joml.Matrix4f projInverse = new org.joml.Matrix4f(p).mul(v.projectionInverse);
        check.accept("bobbing: gbufferModelViewInverse and gbufferProjectionInverse invert this frame's matrices",
                inverse.equals(new org.joml.Matrix4f(), 1.0e-4F) && projInverse.equals(new org.joml.Matrix4f(), 1.0e-4F));
    }

    private static boolean near(float[] data, int i, org.joml.Vector3d position) {
        return Math.abs(data[i] - position.x) < 0.05 && Math.abs(data[i + 1] - position.y) < 0.05
                && Math.abs(data[i + 2] - position.z) < 0.05;
    }

    /** The first colortex5 pixel with {@code renderStage == stage} on a grid over the given screen box. */
    @Nullable
    private static float[] findStage(int stage, float x0, float x1, float y0, float y1) {
        for (float y = y0; y <= y1; y += 0.01F) {
            for (float x = x0; x <= x1; x += 0.01F) {
                float[] pixel = PackPipelines.readTargetPixel(5, x, y);
                if (pixel != null && Math.round(pixel[0]) == stage) {
                    return pixel;
                }
            }
        }
        return null;
    }

    /**
     * Left edge, low (ground) and high (sky): away from the portal in the middle and from the hand
     * on the right.
     */
    private void comparePacked(NativeImage before, NativeImage packed) {
        int w = packed.getWidth();
        int h = packed.getHeight();
        double ground = meanDifference(before, packed, w * 3 / 100, h * 60 / 100, w * 12 / 100, h * 90 / 100, true);
        double sky = meanDifference(before, packed, w * 3 / 100, h * 5 / 100, w * 12 / 100, h * 20 / 100, true);
        check.accept(String.format(Locale.ROOT, "pack: composite inverts the scene outside the portal (error %.1f / %.1f)",
                ground, sky), ground < 10.0 && sky < 10.0);
        double red = redFraction(packed, w * 46 / 100, h * 42 / 100, w * 54 / 100, h * 58 / 100);
        check.accept(String.format(Locale.ROOT, "pack: dimension flag marks the portal (%.0f %% red)", red * 100), red > 0.9);
        double redOutside = redFraction(packed, w * 3 / 100, h * 60 / 100, w * 12 / 100, h * 90 / 100);
        check.accept(String.format(Locale.ROOT, "pack: no flag outside the portal (%.0f %% red)", redOutside * 100),
                redOutside < 0.05);
    }

    /** Mean per-channel difference between a and b, or between (255 - a) and b if {@code inverted}. */
    static double meanDifference(NativeImage a, NativeImage b, int x0, int y0, int x1, int y1, boolean inverted) {
        long sum = 0;
        long count = 0;
        for (int y = y0; y < y1; y++) {
            for (int x = x0; x < x1; x++) {
                int p = a.getPixelRGBA(x, y);
                int q = b.getPixelRGBA(x, y);
                for (int shift = 0; shift < 24; shift += 8) {
                    int expected = p >> shift & 0xFF;
                    if (inverted) {
                        expected = 255 - expected;
                    }
                    sum += Math.abs(expected - (q >> shift & 0xFF));
                }
                count += 3;
            }
        }
        return count == 0 ? 0.0 : (double) sum / count;
    }

    private static double redFraction(NativeImage image, int x0, int y0, int x1, int y1) {
        long red = 0;
        long count = 0;
        for (int y = y0; y < y1; y++) {
            for (int x = x0; x < x1; x++) {
                int p = image.getPixelRGBA(x, y); // ABGR
                int r = p & 0xFF;
                int g = p >> 8 & 0xFF;
                int b = p >> 16 & 0xFF;
                if (r > 240 && g < 15 && b < 15) {
                    red++;
                }
                count++;
            }
        }
        return count == 0 ? 0.0 : (double) red / count;
    }

    /**
     * Loads every pack in {@code dir} and compiles all its programs (no drawing), logging how many
     * compile and the most common errors. Informational: one check that it ran, none per pack.
     */
    static void compileTestPacks(BiConsumer<String, Boolean> check, String dir) {
        if (dir == null || dir.isBlank()) {
            return;
        }
        List<Path> packs;
        try (var entries = Files.list(Path.of(dir))) {
            packs = entries.filter(ShaderPackSource::looksLikePack).sorted().toList();
        } catch (IOException e) {
            check.accept("compile test: list " + dir + " (" + e + ")", false);
            return;
        }
        int programs = 0;
        int compiled = 0;
        int terrain = 0;
        int terrainCompiled = 0;
        // The IS_IRIS path: every program also compiles with Iris's macros switched the other way.
        boolean iris = AetherionConfig.reportAsIris;
        int otherPrograms = 0;
        int otherCompiled = 0;
        // Custom images: the packs' voxel lighting switched on (off by default), so their compute programs compile too.
        int litPrograms = 0;
        int litCompiled = 0;
        int litComputes = 0;
        // Distant Horizons (DH.2): everything again with DISTANT_HORIZONS, and its shadows where the pack has the option.
        int dhPrograms = 0;
        int dhCompiled = 0;
        int dhOther = 0;
        int dhOtherCompiled = 0;
        int dhPacks = 0;
        int wsrPrograms = 0;
        int wsrCompiled = 0;
        for (Path path : packs) {
            try {
                ShaderPack other = ShaderPackLoader.load(path, ShaderPackManager.environment(!iris), java.util.Map.of());
                PackCompileTest.Report otherReport = PackCompileTest.run(other);
                otherPrograms += otherReport.total();
                otherCompiled += otherReport.compiled();
                LOGGER.info("[Aetherion compile test] Iris macros {}: {}", !iris ? "on" : "off", otherReport.summary());
                otherReport.failures().entrySet().stream().limit(3).forEach(f ->
                        LOGGER.info("[Aetherion compile test]   {}: {}", f.getKey(), f.getValue()));
                ShaderPack pack = ShaderPackLoader.load(path, ShaderPackManager.environment(), java.util.Map.of());
                PackCompileTest.Report report = PackCompileTest.run(pack);
                programs += report.total();
                compiled += report.compiled();
                terrain += report.terrainTotal();
                terrainCompiled += report.terrainCompiled();
                LOGGER.info("[Aetherion compile test] {}", report.summary());
                List<java.util.Map<String, String>> dhOptions = pack.options().all().containsKey("DISTANT_HORIZONS_SHADOWMAP")
                        ? List.of(java.util.Map.of(), java.util.Map.of("DISTANT_HORIZONS_SHADOWMAP", "true")) : List.of(java.util.Map.of());
                for (java.util.Map<String, String> options : dhOptions) {
                    ShaderPack dhPack = ShaderPackLoader.load(path, ShaderPackManager.environment().withDistantHorizons(), options);
                    PackCompileTest.Report dhReport = PackCompileTest.run(dhPack);
                    dhPrograms += dhReport.dhTotal();
                    dhCompiled += dhReport.dhCompiled();
                    dhOther += dhReport.total() + dhReport.terrainTotal();
                    dhOtherCompiled += dhReport.compiled() + dhReport.terrainCompiled();
                    dhPacks += options.isEmpty() && dhReport.dhTotal() > 0 ? 1 : 0;
                    LOGGER.info("[Aetherion compile test] with DISTANT_HORIZONS {} {}: {}", options,
                            com.NiceMan9018.AetherionCore.aetherion_core.shader.pack.DhSettings.of(dhPack.properties(), LOGGER::warn),
                            dhReport.summary());
                    dhReport.failures().entrySet().stream().limit(5).forEach(f ->
                            LOGGER.info("[Aetherion compile test]   {}: {}", f.getKey(), f.getValue()));
                }
                java.util.Map<String, String> lit = new java.util.HashMap<>();
                if (pack.options().all().containsKey("COLORED_LIGHTING")) {
                    lit.put("COLORED_LIGHTING", "128");
                }
                if (pack.options().all().containsKey("LPV_ENABLED")) {
                    lit.put("LPV_ENABLED", "true");
                }
                if (!lit.isEmpty() && com.NiceMan9018.AetherionCore.aetherion_core.shader.pipeline.PackPipelines.customImagesActive()) {
                    ShaderPack litPack = ShaderPackLoader.load(path, ShaderPackManager.environment(), lit);
                    PackCompileTest.Report litReport = PackCompileTest.run(litPack);
                    litPrograms += litReport.total();
                    litCompiled += litReport.compiled();
                    int computes = litPack.programSets().values().stream()
                            .mapToInt(set -> set.computes().values().stream().mapToInt(List::size).sum()).sum();
                    litComputes += computes;
                    LOGGER.info("[Aetherion compile test] with {} ({} images, {} compute programs over all folders): {}", lit,
                            litPack.images().all().size(), computes, litReport.summary());
                    litReport.failures().entrySet().stream().limit(3).forEach(f ->
                            LOGGER.info("[Aetherion compile test]   {}: {}", f.getKey(), f.getValue()));
                }
                // Storage buffers (SB.2): Complementary's world-space reflections, with the player's reflection, on top.
                if (lit.containsKey("COLORED_LIGHTING") && pack.options().all().containsKey("WORLD_SPACE_REFLECTIONS")
                        && com.NiceMan9018.AetherionCore.aetherion_core.shader.pipeline.PackPipelines.storageBuffersActive()) {
                    java.util.Map<String, String> wsr = new java.util.HashMap<>(lit);
                    wsr.put("WORLD_SPACE_REFLECTIONS", "1");
                    wsr.put("WORLD_SPACE_PLAYER_REF", "1");
                    ShaderPack wsrPack = ShaderPackLoader.load(path, ShaderPackManager.environment(), wsr);
                    PackCompileTest.Report wsrReport = PackCompileTest.run(wsrPack);
                    wsrPrograms += wsrReport.total();
                    wsrCompiled += wsrReport.compiled();
                    LOGGER.info("[Aetherion compile test] with {} ({} buffers, {} bytes at 1920x1080): {}", wsr,
                            wsrPack.buffers().all().size(), wsrPack.buffers().totalBytes(1920, 1080), wsrReport.summary());
                    wsrReport.failures().entrySet().stream().limit(5).forEach(f ->
                            LOGGER.info("[Aetherion compile test]   {}: {}", f.getKey(), f.getValue()));
                }
                var materials = com.NiceMan9018.AetherionCore.aetherion_core.material.PackMaterials.build(
                        pack.blockMappingsFor("minecraft:overworld"));
                LOGGER.info("[Aetherion compile test]   block.properties: {} entries, ids for {} block states, {} names not in this game",
                        pack.blockMappingsFor("minecraft:overworld").entries().size(), materials.mappedStates(),
                        materials.unknownNames());
                List<String> drawWarnings = new java.util.ArrayList<>();
                int drawStates = 0;
                for (String program : com.NiceMan9018.AetherionCore.aetherion_core.shader.pack.ProgramNames.all()) {
                    if (com.NiceMan9018.AetherionCore.aetherion_core.shader.pack.ProgramNames.isGbuffers(program)
                            && com.NiceMan9018.AetherionCore.aetherion_core.shader.pack.ProgramDrawState.of(
                            pack.properties(), program, drawWarnings::add)
                            != com.NiceMan9018.AetherionCore.aetherion_core.shader.pack.ProgramDrawState.DEFAULT) {
                        drawStates++;
                    }
                }
                LOGGER.info("[Aetherion compile test]   blend/alphaTest: {} gbuffers programs with draw state, warnings: {}",
                        drawStates, drawWarnings);
                report.failures().entrySet().stream().limit(3).forEach(f ->
                        LOGGER.info("[Aetherion compile test]   {}: {}", f.getKey(), f.getValue()));
            } catch (IOException | RuntimeException e) {
                LOGGER.error("[Aetherion compile test] {} could not be tested", path.getFileName(), e);
            }
        }
        check.accept("compile test ran over " + packs.size() + " packs (" + compiled + "/" + programs + " programs compile, "
                        + terrainCompiled + "/" + terrain + " for Aetherion terrain)",
                !packs.isEmpty());
        check.accept(String.format(Locale.ROOT, "compile test: every program compiles with Iris's macros on and off"
                        + " (%s %d/%d, %s %d/%d)", iris ? "on" : "off", compiled, programs, iris ? "off" : "on", otherCompiled,
                        otherPrograms),
                !packs.isEmpty() && programs > 0 && compiled == programs && otherCompiled == otherPrograms
                        && otherPrograms == programs);
        check.accept(String.format(Locale.ROOT, "compile test: every program compiles with DISTANT_HORIZONS (%d/%d for DH's"
                + " vertices in %d packs, %d/%d others)", dhCompiled, dhPrograms, dhPacks, dhOtherCompiled, dhOther),
                dhCompiled == dhPrograms && dhOtherCompiled == dhOther && dhOther > 0);
        if (com.NiceMan9018.AetherionCore.aetherion_core.shader.pipeline.PackPipelines.customImagesActive()) {
            check.accept(String.format(Locale.ROOT, "compile test: every program compiles with the packs' voxel lighting on"
                    + " (%d/%d, %d compute programs)", litCompiled, litPrograms, litComputes),
                    litPrograms == 0 || litCompiled == litPrograms && litComputes > 0);
        }
        if (com.NiceMan9018.AetherionCore.aetherion_core.shader.pipeline.PackPipelines.storageBuffersActive() && wsrPrograms > 0) {
            check.accept(String.format(Locale.ROOT, "compile test: every program compiles with Complementary's world-space"
                    + " reflections on (storage buffers; %d/%d)", wsrCompiled, wsrPrograms), wsrCompiled == wsrPrograms);
        }
    }

    /** Writes the pack from the mod's resources into shaderpacks/aetherion-selftest/. */
    /**
     * Writes the gbuffers test pack (a {@code gbuffers_terrain} that marks colortex5 and writes
     * {@code cameraPosition} into colortex8, a shadow pass, hand and composite checks) into the
     * shaderpacks folder and returns its name, for other mods' self-tests (Phase 5.1: Transitional
     * Gateways), through {@link TestPacks}. Select it with {@code ShaderPackManager.select}.
     */
    static String installGbuffersTestPack() throws IOException {
        install(GBUFFERS_ROOT, GBUFFERS_PACK_NAME, GBUFFERS_FILES);
        return GBUFFERS_PACK_NAME;
    }

    /** DH.3: writes what {@code dh_terrain} gets into targets the test reads back. */
    static String installDhTestPack() throws IOException {
        install("/assets/" + Aetherion_core.MODID + "/selftest/dh/shaders/", "aetherion-selftest-dh", List.of(
                "gbuffers_textured.vsh", "gbuffers_textured.fsh", "gbuffers_basic.vsh", "gbuffers_basic.fsh",
                "dh_terrain.vsh", "dh_terrain.fsh", "dh_water.vsh", "dh_water.fsh", "dh_shadow.vsh", "dh_shadow.fsh", "dh_generic.vsh", "dh_generic.fsh",
                "shadow.vsh", "shadow.fsh", "shaders.properties", "composite.vsh", "composite.fsh", "final.vsh", "final.fsh"));
        return "aetherion-selftest-dh";
    }

    private static void install() throws IOException {
        install(RESOURCE_ROOT, PACK_NAME, FILES);
    }

    private static void install(String resourceRoot, String name, List<String> files) throws IOException {
        Path root = ShaderPackManager.directory().resolve(name).resolve("shaders");
        for (String file : files) {
            try (InputStream in = PackSelfTest.class.getResourceAsStream(resourceRoot + file)) {
                if (in == null) {
                    throw new IOException("missing resource " + resourceRoot + file);
                }
                Path out = root.resolve(file);
                Files.createDirectories(out.getParent());
                Files.write(out, in.readAllBytes());
            }
        }
    }

    /**
     * A pig, a floating diamond and a chest on the surface left of the portal, right of the ground
     * area the frame comparisons read, on the integrated server (they reach the client like any other entity or block change).
     */
    /** The user's "Terrain Renderer" setting while the gbuffers stage turns it off; null outside it. */
    @Nullable
    private Boolean savedTerrainRenderer;
    private int shadowPassesAtSettle;
    private boolean savedCompat;
    private int savedShadowResolution = -1;
    private int savedShadowDistanceCap;
    /** 8.2: the render scale before the test, the full-size picture and counters at its start. */
    private int savedRenderScale = -1;
    private NativeImage scaleFull;
    private int viewWidthFull;
    private int framesScaledAt;
    private int glErrorsAt;
    /** Alpha test step (2026-12-18): the sign and villager it places, and what the sign replaced. */
    private volatile BlockPos alphaSignPos;
    private volatile BlockState alphaSignReplaced;
    private volatile Entity alphaVillager;
    private NativeImage alphaOn;
    private int[] copiesBefore = new int[4];
    private int shadowRebuildsAtSettle;

    private void restoreTerrainRenderer() {
        if (savedTerrainRenderer != null) {
            AetherionConfig.setTerrainRenderer(savedTerrainRenderer);
            savedTerrainRenderer = null;
        }
    }

    @Nullable
    private ItemStack savedMain;
    @Nullable
    private ItemStack savedOff;

    /** Puts {@code main} and {@code off} in the player's hands on the server; nulls put back what was there. */
    private void setHands(Minecraft minecraft, @Nullable ItemStack main, @Nullable ItemStack off) {
        MinecraftServer server = minecraft.getSingleplayerServer();
        if (server == null || minecraft.player == null) {
            return;
        }
        java.util.UUID id = minecraft.player.getUUID();
        boolean restore = main == null;
        server.execute(() -> {
            net.minecraft.server.level.ServerPlayer player = server.getPlayerList().getPlayer(id);
            if (player == null) {
                return;
            }
            if (restore) {
                if (savedMain != null) {
                    player.setItemInHand(net.minecraft.world.InteractionHand.MAIN_HAND, savedMain);
                    player.setItemInHand(net.minecraft.world.InteractionHand.OFF_HAND, savedOff);
                }
                savedMain = null;
                savedOff = null;
            } else {
                savedMain = player.getMainHandItem().copy();
                savedOff = player.getOffhandItem().copy();
                player.setItemInHand(net.minecraft.world.InteractionHand.MAIN_HAND, main);
                player.setItemInHand(net.minecraft.world.InteractionHand.OFF_HAND, off);
            }
        });
    }

    /**
     * 4c.2: the arm through gbuffers_hand at HAND_SOLID, the glass at HAND_TRANSLUCENT, both at the
     * MC_HAND_DEPTH-scaled depth; depthtex2 never holds the hand, depthtex1 only the solid one.
     */
    private void verifyHand(Minecraft minecraft) {
        PackPipelines.TargetImage markers = PackPipelines.readTarget(5);
        PackPipelines.TargetImage depths = PackPipelines.readTarget(10);
        if (markers == null || depths == null) {
            check.accept("hand: colortex5 and colortex10 read back", false);
            return;
        }
        float[] m = markers.data();
        float[] d = depths.data();
        int solid = 0, solidDepthOk = 0, solidNot2 = 0, translucent = 0, translucentIn0 = 0, translucentNot1 = 0;
        for (int i = 0; i < m.length && i < d.length; i += 4) {
            if (m[i + 1] != 8.0F) {
                continue;
            }
            float z = m[i + 2];
            boolean handDepth = z > 0.43F && z < 0.57F;
            if (Math.round(m[i]) == 16) {
                solid++;
                solidDepthOk += handDepth && Math.abs(d[i] - z) < 1.0e-4F ? 1 : 0;
                solidNot2 += d[i + 2] > 0.57F ? 1 : 0;
            } else if (Math.round(m[i]) == 23) {
                translucent++;
                translucentIn0 += handDepth && Math.abs(d[i] - z) < 1.0e-4F ? 1 : 0;
                translucentNot1 += d[i + 1] > 0.57F ? 1 : 0;
            }
        }
        check.accept(String.format(Locale.ROOT, "hand: the arm is drawn by gbuffers_hand at HAND_SOLID with the hand depth,"
                + " in depthtex0 (%d of %d pixels)", solidDepthOk, solid), solid > 500 && solidDepthOk >= solid * 99 / 100);
        check.accept(String.format(Locale.ROOT, "hand: depthtex2 leaves the hand out (%d of %d arm pixels)", solidNot2, solid),
                solid > 500 && solidNot2 == solid);
        check.accept(String.format(Locale.ROOT, "hand: the held glass is drawn at HAND_TRANSLUCENT (gbuffers_hand_water →"
                + " gbuffers_hand), in depthtex0 (%d of %d pixels)", translucentIn0, translucent),
                translucent > 500 && translucentIn0 >= translucent * 99 / 100);
        check.accept(String.format(Locale.ROOT, "hand: depthtex1 leaves the translucent hand out (%d of %d pixels)",
                translucentNot1, translucent), translucent > 500 && translucentNot1 == translucent);
        Screenshot.grab(minecraft.gameDirectory, "aetherion_hand.png", minecraft.getMainRenderTarget(), message -> {
        });
    }

    private final List<net.minecraft.world.entity.Entity> herd = new java.util.ArrayList<>();
    private int groupedDraws;
    private int glintFramesAt;
    private int groupedTexels;

    /**
     * 9.1: pigs and cows, alternating (so vanilla's shared buffer changes render type at every one), in a
     * row ahead of the camera and inside the shadow map. No AI, silent; removed again by {@link #removeHerd}.
     */
    private void placeHerd(Minecraft minecraft) {
        MinecraftServer server = minecraft.getSingleplayerServer();
        if (server == null || pinnedPos == null) {
            return;
        }
        ResourceKey<Level> dimension = minecraft.level.dimension();
        double yaw = Math.toRadians(pinnedYaw);
        Vec3 forward = new Vec3(-Math.sin(yaw), 0.0, Math.cos(yaw));
        Vec3 left = new Vec3(Math.cos(yaw), 0.0, Math.sin(yaw));
        Vec3 eye = pinnedPos;
        server.execute(() -> {
            ServerLevel level = server.getLevel(dimension);
            if (level == null) {
                return;
            }
            for (int i = 0; i < 10; i++) {
                Vec3 at = surface(level, eye.add(forward.scale(8.0)).add(left.scale(-6.0 + 1.4 * i)));
                net.minecraft.world.entity.Mob mob = (i % 2 == 0 ? EntityType.PIG : EntityType.COW).create(level);
                if (mob != null) {
                    mob.moveTo(at.x, at.y, at.z, pinnedYaw + 90.0F, 0.0F);
                    mob.setNoAi(true);
                    mob.setSilent(true);
                    level.addFreshEntity(mob);
                    herd.add(mob);
                }
            }
        });
    }

    private void removeHerd(Minecraft minecraft) {
        MinecraftServer server = minecraft.getSingleplayerServer();
        if (server == null) {
            herd.clear();
            return;
        }
        List<net.minecraft.world.entity.Entity> gone = new java.util.ArrayList<>(herd);
        herd.clear();
        server.execute(() -> gone.forEach(net.minecraft.world.entity.Entity::discard));
    }

    /** Texels of shadowcolor0 written by the herd's pigs and cows (entityId 50001 / 50003 in blue). */
    private static int entityTexels() {
        PackPipelines.TargetImage colors = PackPipelines.readShadow(0);
        if (colors == null) {
            return -1;
        }
        int count = 0;
        for (int i = 0; i < colors.data().length; i += 4) {
            float id = colors.data()[i + 2];
            if (colors.data()[i + 1] == 7.0F && (id == 50001.0F || id == 50003.0F)) {
                count++;
            }
        }
        return count;
    }

    private void placeProps(Minecraft minecraft) {
        MinecraftServer server = minecraft.getSingleplayerServer();
        if (server == null || pinnedPos == null) {
            return;
        }
        ResourceKey<Level> dimension = minecraft.level.dimension();
        double yaw = Math.toRadians(pinnedYaw);
        Vec3 forward = new Vec3(-Math.sin(yaw), 0.0, Math.cos(yaw));
        Vec3 left = new Vec3(Math.cos(yaw), 0.0, Math.sin(yaw));
        Vec3 eye = pinnedPos;
        server.execute(() -> {
            ServerLevel level = server.getLevel(dimension);
            if (level == null) {
                return;
            }
            // Right of the portal (which hides what is behind it since 4b.6a).
            Vec3 pigAt = surface(level, eye.add(forward.scale(5.0)).add(left.scale(-4.0)));
            Pig pig = EntityType.PIG.create(level);
            if (pig != null) {
                pig.moveTo(pigAt.x, pigAt.y, pigAt.z, pinnedYaw + 90.0F, 0.0F);
                pig.setNoAi(true);
                pig.setSilent(true);
                level.addFreshEntity(pig);
                props.add(pig);
            }
            // Blank text: only its background box is drawn (a format without texture coordinates).
            Entity text = EntityType.TEXT_DISPLAY.create(level);
            if (text != null) {
                net.minecraft.nbt.CompoundTag tag = new net.minecraft.nbt.CompoundTag();
                tag.putString("text", "\"          \"");
                tag.putString("billboard", "center");
                tag.putInt("background", 0xC0000000);
                text.load(tag);
                text.moveTo(pigAt.x, pigAt.y + 1.6, pigAt.z, 0.0F, 0.0F);
                level.addFreshEntity(text);
                props.add(text);
            }
            // Beside the portal: behind it, its cleared sky pixels (4b.6b) would hide the diamond's ids.
            Vec3 itemAt = surface(level, eye.add(forward.scale(2.5)).add(left.scale(1.7)));
            ItemEntity diamond = new ItemEntity(level, itemAt.x, itemAt.y + 0.6, itemAt.z, new ItemStack(Items.DIAMOND));
            diamond.setNoGravity(true);
            diamond.setDeltaMovement(Vec3.ZERO);
            diamond.setNeverPickUp();
            diamond.setUnlimitedLifetime();
            level.addFreshEntity(diamond);
            props.add(diamond);
            // Left of the portal, past the diamond.
            BlockPos chest = BlockPos.containing(surface(level, eye.add(forward.scale(6.0)).add(left.scale(5.0))));
            chestReplaced = level.getBlockState(chest);
            chestPos = chest;
            level.setBlock(chest, Blocks.CHEST.defaultBlockState(), 3);
            // IP.1: glowstone (light 15, not in block.properties) set into the ground left of the portal, nearer than the chest
            // (a block standing on the chest instead made ~5 % more ground find "translucent above" in the shadow
            // map: open, see docs, Iris parity IP.1).
            BlockPos light = BlockPos.containing(surface(level, eye.add(forward.scale(4.0)).add(left.scale(4.0)))).below();
            lightReplaced = level.getBlockState(light);
            lightPos = light;
            level.setBlock(light, Blocks.GLOWSTONE.defaultBlockState(), 3);
            // On the ground 1.5 blocks ahead, right of centre: in front of the lower part of the portal
            // (2 blocks ahead, full screen height), clear of the samples on the left. Translucent
            // terrain of the player's world, drawn after the portal.
            BlockPos glass = BlockPos.containing(eye.add(forward.scale(1.5)).add(left.scale(-0.5)).add(0.0, 0.5, 0.0));
            LOGGER.info("[Aetherion self-test] glass at {} (eye {}), was {}", glass, eye, level.getBlockState(glass));
            if (level.getBlockState(glass).canBeReplaced()) {
                glassReplaced = level.getBlockState(glass);
                glassPos = glass;
                level.setBlock(glass, Blocks.LIGHT_BLUE_STAINED_GLASS.defaultBlockState(), 3);
            }
        });
    }

    private static Vec3 surface(ServerLevel level, Vec3 at) {
        BlockPos column = BlockPos.containing(at);
        int y = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, column.getX(), column.getZ());
        return new Vec3(column.getX() + 0.5, y, column.getZ() + 0.5);
    }

    private void removeProps(Minecraft minecraft) {
        MinecraftServer server = minecraft.getSingleplayerServer();
        if (server == null) {
            return;
        }
        List<Entity> placed = List.copyOf(props);
        props.clear();
        BlockPos chest = chestPos;
        BlockState replaced = chestReplaced;
        chestPos = null;
        chestReplaced = null;
        BlockPos glass = glassPos;
        BlockState glassBefore = glassReplaced;
        glassPos = null;
        glassReplaced = null;
        BlockPos light = lightPos;
        BlockState lightBefore = lightReplaced;
        lightPos = null;
        lightReplaced = null;
        server.execute(() -> {
            placed.forEach(Entity::discard);
            ServerLevel level = server.getLevel(minecraft.level.dimension());
            if (level != null && glass != null && glassBefore != null) {
                level.setBlock(glass, glassBefore, 3);
            }
            if (level != null && light != null && lightBefore != null) {
                level.setBlock(light, lightBefore, 3);
            }
            if (level != null && chest != null && replaced != null) {
                level.removeBlockEntity(chest);
                level.setBlock(chest, replaced, 3);
            }
        });
    }

    private IrisApiProbe irisProbe;

    private IrisApiProbe irisProbe() {
        if (irisProbe == null) {
            try {
                irisProbe = new IrisApiProbe();
            } catch (ReflectiveOperationException e) {
                throw new IllegalStateException("Iris API layer not found", e);
            }
        }
        return irisProbe;
    }

    /** Selects a pack; {@link #newPackRunning} then waits for that load, not the pack current before it. */
    private void selectAndAwait(String name) {
        packBeforeSelect = ShaderPackManager.current();
        newPackSeen = false;
        ShaderPackManager.select(name, message -> LOGGER.info("[Aetherion self-test] {}", message));
    }

    /** True once the pack selected by {@link #selectAndAwait} is current and its pipeline has run {@code frames} frames. */
    private boolean newPackRunning(int frames) {
        Object current = ShaderPackManager.current();
        if (!newPackSeen) {
            if (current == null || current == packBeforeSelect || !PackPipelines.isActive()) {
                return false;
            }
            newPackSeen = true;
            framesAtLoad = PackPipelines.framesRun;
        }
        return PackPipelines.framesRun >= framesAtLoad + frames;
    }

    /** CI.2: what each stage of the images test pack left in its images. */
    private void verifyCustomImages() {
        int[] stats = PackPipelines.customImageStats();
        int[] result = PackPipelines.readCustomImage("result");
        int[] setup = PackPipelines.readCustomImage("setupImg");
        int[] shadowCount = PackPipelines.readCustomImage("shadowCount");
        var current = ShaderPackManager.current();
        check.accept(String.format(Locale.ROOT, "custom images: pack loaded with IRIS_FEATURE_CUSTOM_IMAGES, 4 images made,"
                        + " 3 compute programs (flag %s, images %d, computes %d)",
                        current != null && current.environment().defines().containsKey("IRIS_FEATURE_CUSTOM_IMAGES"), stats[0], stats[2]),
                current != null && current.environment().defines().containsKey("IRIS_FEATURE_CUSTOM_IMAGES")
                        && stats[0] == 4 && stats[2] == 3);
        if (result == null || setup == null || shadowCount == null) {
            check.accept("custom images: result images readable", false);
            return;
        }
        LOGGER.info("[Aetherion self-test] custom images: result {}, setupImg {}, shadowCount {}, stats {}",
                Arrays.toString(result), Arrays.toString(setup), Arrays.toString(shadowCount), Arrays.toString(stats));
        check.accept(String.format(Locale.ROOT, "custom images: setup ran once in %d frames and its image is kept"
                + " (runs %d, value %d)", PackPipelines.framesRun - framesAtLoad, setup[0], setup[1]), setup[0] == 1 && setup[1] == 22);
        check.accept(String.format(Locale.ROOT, "custom images: cleared images are emptied every frame (%d frames cleared)", stats[1]),
                stats[1] >= 10);
        check.accept("custom images: the shadow pass writes an image from its vertex shader and shadowcomp reads it (result[0] = "
                + result[0] + ")", result[0] == 1);
        check.accept("custom images: a compute program reads another image through its 1D integer sampler (result[1] = "
                + result[1] + ", expected 22)", result[1] == 22);
        check.accept("custom images: a composite pass with only a compute program runs after shadowcomp and sees its write"
                + " (result[2] = " + result[2] + ")", result[2] == 1);
        check.accept("custom images: routed terrain fragments write an image (result[3] = " + result[3] + " fragments)",
                result[3] > 1000);
        check.accept("custom images: a full-screen pass reads a 3D float image through a filtering sampler and writes an image"
                + " (result[4] = " + result[4] + ", expected 50; result[5] = " + result[5] + ", expected 77)",
                result[4] == 50 && result[5] == 77);
        check.accept("custom images: the shadow pass draws terrain with its terrain renderStage, as packs that voxelize there"
                + " need (result[6] = " + result[6] + " of " + shadowCount[0] + " vertices)", result[6] > 0);
        check.accept("custom images: compute programs dispatched every frame (" + stats[3] + " dispatches)", stats[3] >= 20);
    }

    /** SB.1: what each stage of the images test pack left in its storage buffers. */
    private long sbSetBytes;
    private int sbGlErrors;

    private void verifyStorageBuffers() {
        long[] stats = PackPipelines.storageBufferStats();
        var current = ShaderPackManager.current();
        boolean flag = current != null && current.environment().defines().containsKey("IRIS_FEATURE_SSBO");
        RenderTarget main = Minecraft.getInstance().getMainRenderTarget();
        long relative = 4L * (main.width / 2) * (main.height / 2);
        check.accept(String.format(Locale.ROOT, "storage buffers: pack loaded with IRIS_FEATURE_SSBO, 3 buffers made at their"
                        + " sizes (flag %s, buffers %d; sizes %d, %d, %d, expected 64, %d, 16)", flag, stats[0], stats[3], stats[4],
                        stats[5], relative),
                flag && stats[0] == 3 && stats[3] == 64 && stats[4] == relative && stats[5] == 16);
        int[] buf0 = PackPipelines.readStorageBuffer(0, 16);
        int[] buf2 = PackPipelines.readStorageBuffer(2, 4);
        if (buf0 == null || buf2 == null) {
            check.accept("storage buffers: buffers readable", false);
            return;
        }
        int frames = PackPipelines.framesRun - framesAtLoad;
        LOGGER.info("[Aetherion self-test] storage buffers: buf0 {}, buf2 {}, stats {}, frames {}", Arrays.toString(buf0),
                Arrays.toString(buf2), Arrays.toString(stats), frames);
        check.accept("storage buffers: a compute program writes a buffer once (setup) and it is kept (buf0[0] = " + buf0[0]
                + ", expected 7)", buf0[0] == 7);
        check.accept("storage buffers: the shadow pass writes a buffer from its vertex shader (buf0[1] = " + buf0[1] + " vertices)",
                buf0[1] > 0);
        check.accept("storage buffers: routed terrain fragments write a buffer (buf0[2] = " + buf0[2] + " fragments)",
                buf0[2] > 1000);
        check.accept(String.format(Locale.ROOT, "storage buffers: contents are kept from frame to frame, never cleared"
                + " (composite1 counted %d frames of about %d)", buf0[3], frames), buf0[3] >= 10 && buf0[3] <= frames + 5);
        check.accept("storage buffers: a buffer starts with its file's bytes, the rest zeros (buf2 = " + Arrays.toString(buf2)
                + ", expected [42, 43, 44, 0]; composite1 read " + buf0[4] + ")",
                buf2[0] == 42 && buf2[1] == 43 && buf2[2] == 44 && buf2[3] == 0 && buf0[4] == 42);
        check.accept(String.format(Locale.ROOT, "storage buffers: a screen-relative buffer has its length in the shader (%d words,"
                + " expected %d)", buf0[5], relative / 4), buf0[5] == relative / 4);
        check.accept("storage buffers: a full-screen pass sees what a compute program wrote (buf0[6] = " + buf0[6] + ")",
                buf0[6] == 7);
        check.accept(String.format(Locale.ROOT, "storage buffers: bound every frame (%d binds in %d frames)", stats[1], frames),
                stats[1] >= frames);
    }

    private void finishWithoutPack(Minecraft minecraft) {
        removeProps(minecraft);
        if (baseline != null) {
            baseline.close();
            baseline = null;
        }
        ShaderPackManager.disable();
        restore(minecraft);
        next(Step.DONE);
    }

    /**
     * Optional last stage ({@code -PshowPack=<zip>}): a real pack runs over the same view in the
     * morning, for a screenshot with real shadows, and the checks that need no knowledge of the pack.
     */
    private boolean startRealPack(Minecraft minecraft) {
        String zip = System.getProperty("aetherion.showPack", "");
        if (zip.isBlank()) {
            return false;
        }
        java.nio.file.Path source = java.nio.file.Path.of(zip);
        java.nio.file.Path copy = ShaderPackManager.directory().resolve(source.getFileName().toString());
        try {
            if (!java.nio.file.Files.exists(copy)) {
                java.nio.file.Files.createDirectories(copy.getParent());
                java.nio.file.Files.copy(source, copy);
            }
        } catch (IOException e) {
            check.accept("real pack: copied into the shaderpacks folder (" + e + ")", false);
            return false;
        }
        MinecraftServer server = minecraft.getSingleplayerServer();
        if (server != null) {
            ResourceKey<Level> dimension = minecraft.level.dimension();
            server.execute(() -> {
                ServerLevel level = server.getLevel(dimension);
                if (level != null) {
                    level.setDayTime(2500L); // morning: long shadows
                }
            });
        }
        realGlErrors = PackPipelines.glErrors;
        framesAtLoad = PackPipelines.framesRun;
        realPackName = copy.getFileName().toString();
        ShaderPackManager.select(realPackName, message -> LOGGER.info("[Aetherion self-test] {}", message));
        return true;
    }

    private String realPackName;
    private boolean irisSaved;
    private int irisPhase;
    private int irisPhaseTick;
    private ShaderPack irisPackBefore;
    private NativeImage irisFirst;
    private NativeImage irisNoise;
    private NativeImage irisOther;
    private List<String> irisOtherFailures = List.of();
    private int irisOtherErrors;

    /**
     * The IS_IRIS path: the same scene with the real pack under the setting as it is and with Iris's
     * macros switched the other way (a pack reload each way). Both loads must work with every
     * geometry program compiled and no GL errors; the two pictures are saved for a look, and how
     * much they differ is logged against two pictures of the same setting. Returns true when done.
     */
    private boolean irisStep(Minecraft minecraft, int ticks) {
        switch (irisPhase) {
            case 0 -> {
                if (ticks == 20) {
                    irisFirst = Screenshot.takeScreenshot(minecraft.getMainRenderTarget());
                } else if (ticks == 30) {
                    irisNoise = Screenshot.takeScreenshot(minecraft.getMainRenderTarget());
                    irisSaved = AetherionConfig.reportAsIris;
                    if (realPackName == null) {
                        check.accept("real pack: Iris macros switched (no pack name)", false);
                        irisPhase = 3;
                        return true;
                    }
                    reloadWithIris(!irisSaved);
                    irisPhase = 1;
                    irisPhaseTick = ticks;
                }
            }
            case 1 -> {
                if (reloaded(ticks)) {
                    irisOther = Screenshot.takeScreenshot(minecraft.getMainRenderTarget());
                    irisOtherFailures = List.copyOf(PackPipelines.geometryFailures());
                    irisOtherErrors = PackPipelines.glErrors - realGlErrors;
                    reloadWithIris(irisSaved);
                    irisPhase = 2;
                    irisPhaseTick = ticks;
                } else if (ticks > irisPhaseTick + 600) {
                    check.accept("real pack: reloaded with Iris's macros " + (irisSaved ? "off" : "on") + " (timed out)", false);
                    reloadWithIris(irisSaved);
                    irisPhase = 3;
                    return true;
                }
            }
            case 2 -> {
                if (reloaded(ticks) || ticks > irisPhaseTick + 600) {
                    boolean back = ShaderPackManager.current() != null && ticks <= irisPhaseTick + 600;
                    String on = irisSaved ? "on" : "off";
                    String off = irisSaved ? "off" : "on";
                    double noise = changedBesidePortal(irisFirst, irisNoise);
                    double changed = changedBesidePortal(irisFirst, irisOther);
                    saveImage(minecraft, irisFirst, "aetherion_iris_" + on + ".png");
                    saveImage(minecraft, irisOther, "aetherion_iris_" + off + ".png");
                    check.accept(String.format(Locale.ROOT, "real pack: loads and draws with Iris's macros %s as well as %s"
                                    + " (geometry programs failed: %s; new GL errors: %d; %.2f %% of pixels change a lot,"
                                    + " %.2f %% between two pictures of the same setting); back to %s: %s", off, on,
                                    irisOtherFailures, irisOtherErrors, changed * 100, noise * 100, on, back),
                            irisOtherFailures.isEmpty() && irisOtherErrors == 0 && back
                                    && PackPipelines.geometryFailures().isEmpty());
                    irisFirst.close();
                    irisNoise.close();
                    irisOther.close();
                    irisPhase = 3;
                    return true;
                }
            }
            default -> {
                return true;
            }
        }
        return false;
    }

    private int wsrPhase;
    @Nullable
    private Map<String, String> wsrSaved;

    /**
     * SB.2: the real pack with its world-space reflections on (Complementary: coloured lighting 128,
     * reflections and the player's reflection), which keep their data in storage buffers. Checks
     * both buffers are made at their declared sizes, the shadow pass fills the face buffer and the
     * player's vertices reach the player buffer, with no failed program or GL error; then puts the
     * user's saved options back. Packs without the option are skipped.
     */
    private boolean wsrStep(Minecraft minecraft, int ticks) {
        switch (wsrPhase) {
            case 0 -> {
                ShaderPack pack = ShaderPackManager.current();
                if (pack == null || !pack.options().all().containsKey("WORLD_SPACE_REFLECTIONS")
                        || !pack.options().all().containsKey("COLORED_LIGHTING") || !PackPipelines.storageBuffersActive()) {
                    check.accept("real pack: world-space reflections skipped (no such option, or no storage buffers)", true);
                    wsrPhase = 3;
                    return true;
                }
                if (!AetherionConfig.reportAsIris) {
                    // Complementary declares renderStage, which its voxelization reads, only on its Iris path: with
                    // Iris Code Paths off its coloured lighting and reflections do not compile (as on OptiFine).
                    check.accept("real pack: world-space reflections skipped (they need the pack's Iris code paths, which are"
                            + " off)", true);
                    wsrPhase = 3;
                    return true;
                }
                wsrSaved = new java.util.TreeMap<>(pack.options().changedValues());
                Map<String, String> on = new java.util.TreeMap<>(wsrSaved);
                on.put("COLORED_LIGHTING", "128");
                on.put("WORLD_SPACE_REFLECTIONS", "1");
                if (pack.options().all().containsKey("WORLD_SPACE_PLAYER_REF")) {
                    on.put("WORLD_SPACE_PLAYER_REF", "1");
                }
                realGlErrors = PackPipelines.glErrors;
                irisPackBefore = pack;
                framesAtLoad = PackPipelines.framesRun;
                irisPhaseTick = ticks;
                try {
                    ShaderPackManager.setOptions(on, message -> LOGGER.info("[Aetherion self-test] {}", message));
                } catch (IOException e) {
                    check.accept("real pack: world-space reflections switched on (" + e + ")", false);
                    wsrPhase = 3;
                    return true;
                }
                wsrPhase = 1;
            }
            case 1 -> {
                if (reloaded(ticks) && ticks > irisPhaseTick + 100) {
                    long[] stats = PackPipelines.storageBufferStats();
                    var current = ShaderPackManager.current();
                    long expected = current == null ? -1 : current.buffers().byIndex(0) == null ? -1
                            : current.buffers().byIndex(0).bytes();
                    int[] faces = PackPipelines.readStorageBuffer(0, (int) Math.min(Integer.MAX_VALUE, Math.max(0, stats[3] / 4)));
                    int[] player = PackPipelines.readStorageBuffer(3, 216 * 4);
                    long facesSet = faces == null ? -1 : java.util.Arrays.stream(faces).filter(v -> v != 0).count();
                    long playerSet = player == null ? -1 : java.util.Arrays.stream(player).filter(v -> v != 0).count();
                    List<String> failures = List.copyOf(PackPipelines.geometryFailures());
                    int errors = PackPipelines.glErrors - realGlErrors;
                    LOGGER.info("[Aetherion self-test] world-space reflections F3: {}", PackPipelines.packMemoryLine());
                    LOGGER.info("[Aetherion self-test] world-space reflections: buffers {}, face words set {}, player words set {},"
                            + " failures {}, GL errors {}", java.util.Arrays.toString(stats), facesSet, playerSet, failures, errors);
                    saveImage(minecraft, Screenshot.takeScreenshot(minecraft.getMainRenderTarget()), "aetherion_wsr_on.png");
                    check.accept(String.format(Locale.ROOT, "real pack: world-space reflections load with both storage buffers"
                                    + " at their sizes (%d buffers; %d and %d bytes, expected %d and 5376), no failed program (%s),"
                                    + " no new GL errors (%d)", stats[0], stats[3], stats[6], expected, failures, errors),
                            stats[0] == 2 && stats[3] == expected && stats[6] == 5376 && failures.isEmpty() && errors == 0);
                    check.accept(String.format(Locale.ROOT, "real pack: the shadow pass fills the reflection face buffer"
                            + " (%d of %d words set)", facesSet, faces == null ? 0 : faces.length), facesSet > 1000);
                    check.accept(String.format(Locale.ROOT, "real pack: the player's vertices reach the player buffer from the"
                            + " shadow pass (%d of %d words set)", playerSet, player == null ? 0 : player.length), playerSet > 100);
                    restoreWsrOptions(ticks);
                    wsrPhase = 2;
                } else if (ticks > irisPhaseTick + 900) {
                    check.accept("real pack: reloaded with world-space reflections on (timed out)", false);
                    restoreWsrOptions(ticks);
                    wsrPhase = 2;
                }
            }
            case 2 -> {
                if (reloaded(ticks) || ticks > irisPhaseTick + 900) {
                    long[] stats = PackPipelines.storageBufferStats();
                    long[] live = PackPipelines.liveStorageBuffers();
                    check.accept("real pack: back to the saved options after the reflections, their 51 MB of buffers given back"
                                    + " (buffers " + stats[0] + "; live " + live[0] + " buffers, " + live[1] + " bytes)",
                            ShaderPackManager.current() != null && stats[0] == 0 && live[0] == 0 && live[1] == 0);
                    wsrPhase = 3;
                    return true;
                }
            }
            default -> {
                return true;
            }
        }
        return false;
    }

    private void restoreWsrOptions(int ticks) {
        irisPackBefore = ShaderPackManager.current();
        framesAtLoad = PackPipelines.framesRun;
        irisPhaseTick = ticks;
        try {
            ShaderPackManager.setOptions(wsrSaved == null ? Map.of() : wsrSaved,
                    message -> LOGGER.info("[Aetherion self-test] {}", message));
        } catch (IOException e) {
            check.accept("real pack: saved options put back after the reflections (" + e + ")", false);
        }
    }

    /** Sets the IS_IRIS setting (through the setter: a reload resets the fields from the file) and reloads the real pack. */
    private void reloadWithIris(boolean iris) {
        AetherionConfig.setReportAsIris(iris);
        irisPackBefore = ShaderPackManager.current();
        framesAtLoad = PackPipelines.framesRun;
        ShaderPackManager.select(realPackName, message -> LOGGER.info("[Aetherion self-test] {}", message));
    }

    /** The reload replaced the pack, and 40 frames have been drawn with it. */
    private boolean reloaded(int ticks) {
        ShaderPack current = ShaderPackManager.current();
        if (current == null || current == irisPackBefore) {
            return false;
        }
        // The pack loads on a worker thread while frames go on: count the frames from when it arrived,
        // so the pipeline built for it has run (counting from the request, a slow load could be "done" in
        // the frame it arrived, still showing the old pipeline's buffers).
        if (current != reloadSeenPack) {
            reloadSeenPack = current;
            reloadSeenFrames = PackPipelines.framesRun;
        }
        return PackPipelines.framesRun >= reloadSeenFrames + 40 && ticks > irisPhaseTick + 40;
    }

    @Nullable
    private ShaderPack reloadSeenPack;
    private long reloadSeenFrames;

    private int realGlErrors;

    private NativeImage cullOff;
    private NativeImage cullNoise;
    private NativeImage cullOn;
    private int cullCulled;
    private long cullSavedTime = -1;
    private final List<BlockPos> cullRoof = new java.util.ArrayList<>();

    /**
     * 9.2: the shadow pass leaves out sections whose shadow cannot reach the camera's view. Under the
     * real pack, at a fixed time of day, the camera turns away from the light and a 12×12 stone roof is
     * put far up along the light, behind it, so that its shadow falls on the ground ahead and to the side of the camera (beside the
     * portal, whose inside is left out of the comparison: the other world there changes on its own) (and the ground below the
     * roof, which loses sky light, lies far to the side). Pictures, with the world and the
     * pack's clock held still ({@link #holdStill}): culling off twice (the noise floor), culling on (must change no more than that), and the
     * negative control without the sweep along the light (the roof's sections are left out, so its
     * shadow must vanish). Returns true when done.
     */
    private boolean shadowCullStep(Minecraft minecraft, int ticks) {
        MinecraftServer server = minecraft.getSingleplayerServer();
        if (ticks == 1) {
            cullRoofTick = 0;
            if (server == null || pinnedPos == null || minecraft.level == null) {
                check.accept("real pack: shadow culling test set up (no server or position)", false);
                return true;
            }
            cullSavedTime = minecraft.level.getDayTime();
            ResourceKey<Level> dimension = minecraft.level.dimension();
            server.execute(() -> {
                ServerLevel level = server.getLevel(dimension);
                if (level != null) {
                    level.setDayTime(4000L); // sun 30° east of the zenith: shadows fall west
                }
            });
        } else if (cullRoofTick == 0 && ticks > 200) {
            check.accept("real pack: shadow culling test set up (the client's time of day never reached 4000: "
                    + minecraft.level.getDayTime() + ")", false);
            return true;
        } else if (cullRoofTick == 0) {
            // The client hears the new time from the server's time packet (about once a second): the
            // sun's direction is right only once it has, and a frame has been drawn with it.
            long time = minecraft.level.getDayTime() % 24000L;
            if (ticks < 30 || time < 4000L || time > 4200L) {
                return false;
            }
            cullRoofTick = ticks;
            org.joml.Vector3f toLight = PackPipelines.towardLight();
            ResourceKey<Level> dimension = minecraft.level.dimension();
            if (toLight != null) {
                // Face away from the light, so the roof (up along the light) is behind the camera, far outside
                // even the widened view culling tests: facing the start spot's way, a pack whose sun path is
                // tilted toward it (Complementary: about 40°) put the roof on the widened view's top edge,
                // where it was kept with or without the sweep.
                cullSavedYaw = pinnedYaw;
                pinnedYaw = (float) Math.toDegrees(Math.atan2(toLight.x, -toLight.z));
            }
            double yaw = Math.toRadians(pinnedYaw);
            Vec3 forward = new Vec3(-Math.sin(yaw), 0.0, Math.cos(yaw));
            Vec3 side = new Vec3(Math.cos(yaw), 0.0, Math.sin(yaw));
            Vec3 feet = pinnedPos;
            if (server == null || toLight == null || toLight.y < 0.3F) {
                check.accept("real pack: shadow culling test set up (light " + toLight + ")", false);
                if (!Float.isNaN(cullSavedYaw)) {
                    pinnedYaw = cullSavedYaw;
                    cullSavedYaw = Float.NaN;
                }
                return true;
            }
            server.execute(() -> {
                ServerLevel level = server.getLevel(dimension);
                if (level == null) {
                    return;
                }
                Vec3 target = surface(level, feet.add(forward.scale(10.0)).add(side.scale(8.0)));
                // About 90 blocks above the target, along the light: far outside the view, inside the shadow map.
                double along = 90.0 / toLight.y;
                BlockPos centre = BlockPos.containing(target.x + toLight.x * along, target.y + 90.0, target.z + toLight.z * along);
                for (int dx = -6; dx < 6; dx++) {
                    for (int dz = -6; dz < 6; dz++) {
                        BlockPos pos = centre.offset(dx, 0, dz);
                        if (level.getBlockState(pos).isAir()) {
                            level.setBlock(pos, Blocks.STONE.defaultBlockState(), 3);
                            cullRoof.add(pos);
                        }
                    }
                }
            });
            PackPipelines.shadowViewCulling = false;
        } else if (ticks == cullRoofTick + 60) {
            holdStill(minecraft, true); // the roof is built and meshed
        } else if (ticks == cullRoofTick + 80) {
            cullOff = Screenshot.takeScreenshot(minecraft.getMainRenderTarget());
        } else if (ticks == cullRoofTick + 90) {
            cullNoise = Screenshot.takeScreenshot(minecraft.getMainRenderTarget());
            PackPipelines.shadowViewCulling = true;
        } else if (ticks == cullRoofTick + 100) {
            cullOn = Screenshot.takeScreenshot(minecraft.getMainRenderTarget());
            cullCulled = PackPipelines.shadowViewCulled();
            com.NiceMan9018.AetherionCore.aetherion_core.chunk.ShadowViewCull.noSweepForTest = true;
        } else if (ticks == cullRoofTick + 110) {
            NativeImage noSweep = Screenshot.takeScreenshot(minecraft.getMainRenderTarget());
            int noSweepCulled = PackPipelines.shadowViewCulled();
            com.NiceMan9018.AetherionCore.aetherion_core.chunk.ShadowViewCull.noSweepForTest = false;
            double noise = changedBesidePortal(cullOff, cullNoise, STILL_THRESHOLD);
            double changed = changedBesidePortal(cullOff, cullOn, STILL_THRESHOLD);
            double control = changedBesidePortal(cullOff, noSweep, STILL_THRESHOLD);
            saveImage(minecraft, cullOff, "aetherion_shadowcull_off.png");
            saveImage(minecraft, cullOn, "aetherion_shadowcull_on.png");
            saveImage(minecraft, noSweep, "aetherion_shadowcull_nosweep.png");
            check.accept(String.format(Locale.ROOT, "real pack: the shadow pass leaves out sections whose shadow cannot reach the view"
                            + " (%d sections) and the picture stays the same (%.2f %% of pixels change, %.2f %% between two"
                            + " pictures without culling; %d roof blocks)", cullCulled, changed * 100, noise * 100, cullRoof.size()),
                    cullCulled > 0 && !cullRoof.isEmpty() && changed <= noise + 0.001);
            check.accept(String.format(Locale.ROOT, "real pack: negative control: without the sweep along the light the roof's shadow"
                            + " is lost (%.2f %% of pixels change, %d sections left out)", control * 100, noSweepCulled),
                    control > noise + 0.01 && noSweepCulled > cullCulled);
            noSweep.close();
            cullOn.close();
            cullOff.close();
            cullNoise.close();
            holdStill(minecraft, false);
            removeRoof(minecraft, false); // the time of day stays until the mipmap pictures are taken
        } else if (ticks == cullRoofTick + 140) {
            holdStill(minecraft, true);
        } else if (ticks == cullRoofTick + 160) {
            // 9.2: mipmaps only for the targets a pass declares (Complementary: 2 a frame), against the old
            // rule (every pass sampling a target flagged anywhere). The picture must stay the same, measured
            // against two pictures under the same rule.
            cullNoise = Screenshot.takeScreenshot(minecraft.getMainRenderTarget());
        } else if (ticks == cullRoofTick + 170) {
            mipDeclared = PackPipelines.mipmapGenerationsLastFrame();
            cullOff = Screenshot.takeScreenshot(minecraft.getMainRenderTarget());
            PackPipelines.mipmapEveryReaderForTest = true;
        } else if (ticks == cullRoofTick + 180) {
            cullOn = Screenshot.takeScreenshot(minecraft.getMainRenderTarget());
            int every = PackPipelines.mipmapGenerationsLastFrame();
            PackPipelines.mipmapEveryReaderForTest = false;
            double changed = changedBesidePortal(cullOn, cullOff, STILL_THRESHOLD);
            double noise = changedBesidePortal(cullOff, cullNoise, STILL_THRESHOLD);
            saveImage(minecraft, cullOff, "aetherion_mipmaps_declared.png");
            saveImage(minecraft, cullOn, "aetherion_mipmaps_every.png");
            int filtered = PackPipelines.mipmapFilteredTextures();
            check.accept("real pack: no colour texture is left with mipmap filtering after the frame (" + filtered + ")", filtered == 0);
            // Only Complementary samples mipmaps nowhere but in the passes that declare them. Other packs may
            // sample one elsewhere (Bliss), where the old rule gives another picture than Iris does.
            boolean complementary = showsComplementary();
            check.accept(String.format(Locale.ROOT, "real pack: mipmaps only before the passes that declare them (%d a frame, %d with the"
                            + " old rule)" + (complementary ? " and the picture stays the same" : "") + " (%.2f %% of pixels change, %.2f %% between two"
                            + " pictures with the same rule)", mipDeclared, every, changed * 100, noise * 100),
                    mipDeclared >= 0 && mipDeclared <= every && noise <= 0.001
                            && (!complementary || changed <= noise + 0.001 && mipDeclared == 2 && every > 2));
            cullNoise.close();
            cullOn.close();
            cullOff.close();
            copiesBefore = PackPipelines.copyStats();
        } else if (ticks == cullRoofTick + 200) {
            // Kept targets (TAA history) swap their textures at the end of the frame instead of being copied.
            int[] now = PackPipelines.copyStats();
            double frames = Math.max(1, now[0] - copiesBefore[0]);
            double depth = (now[1] - copiesBefore[1]) / frames;
            check.accept(String.format(Locale.ROOT, "real pack: at most two depth copies a frame (%.2f), and kept targets are swapped"
                            + " (%.2f a frame, %.2f copied)", depth, (now[2] - copiesBefore[2]) / frames, (now[3] - copiesBefore[3]) / frames),
                    depth > 0.9 && depth < 2.1 && (!showsComplementary() || now[2] > copiesBefore[2]));
            cullNoise = Screenshot.takeScreenshot(minecraft.getMainRenderTarget());
        } else if (ticks == cullRoofTick + 210) {
            cullOff = Screenshot.takeScreenshot(minecraft.getMainRenderTarget());
            com.NiceMan9018.AetherionCore.aetherion_core.shader.target.PackTargets.carryByCopyForTest = true;
        } else if (ticks == cullRoofTick + 220) {
            cullOn = Screenshot.takeScreenshot(minecraft.getMainRenderTarget());
            com.NiceMan9018.AetherionCore.aetherion_core.shader.target.PackTargets.carryByCopyForTest = false;
            double changed = changedBesidePortal(cullOff, cullOn, STILL_THRESHOLD);
            double noise = changedBesidePortal(cullOff, cullNoise, STILL_THRESHOLD);
            check.accept(String.format(Locale.ROOT, "real pack: swapping kept targets gives the same picture as copying them"
                    + " (%.2f %% of pixels change, %.2f %% between two pictures)", changed * 100, noise * 100),
                    noise <= 0.001 && changed <= noise + 0.001);
            cullNoise.close();
            cullOn.close();
            cullOff.close();
            holdStill(minecraft, false);
            removeRoof(minecraft, true);
            if (!Float.isNaN(cullSavedYaw)) {
                pinnedYaw = cullSavedYaw;
                cullSavedYaw = Float.NaN;
            }
            return true;
        }
        return false;
    }

    /**
     * Ticks (sun, water, particles, mobs) and the pack's clock (waves, clouds, dither) stop, so pictures
     * taken at different times differ only by what the test changed. Moving, one pair of pictures was a
     * noise floor anywhere from 0.3 to 1.9 % and the checks failed at random.
     */
    static void holdStill(Minecraft minecraft, boolean still) {
        com.NiceMan9018.AetherionCore.aetherion_core.shader.uniform.UniformValues.holdClockForTest = still;
        MinecraftServer server = minecraft.getSingleplayerServer();
        if (server != null) {
            server.execute(() -> server.tickRateManager().setFrozen(still));
        }
    }

    private int mipDeclared;
    private int cullRoofTick;
    private float cullSavedYaw = Float.NaN;

    /**
     * Removes the roof; with {@code restoreTime}, also puts the time of day back. The client gets the
     * time about once a second, so it is restored only after the last pictures taken at the roof's time.
     */
    private void removeRoof(Minecraft minecraft, boolean restoreTime) {
        MinecraftServer server = minecraft.getSingleplayerServer();
        List<BlockPos> roof = List.copyOf(cullRoof);
        cullRoof.clear();
        long time = restoreTime ? cullSavedTime : -1L;
        if (server == null || minecraft.level == null) {
            return;
        }
        ResourceKey<Level> dimension = minecraft.level.dimension();
        server.execute(() -> {
            ServerLevel level = server.getLevel(dimension);
            if (level == null) {
                return;
            }
            for (BlockPos pos : roof) {
                level.setBlock(pos, Blocks.AIR.defaultBlockState(), 3);
            }
            if (time >= 0) {
                level.setDayTime(time);
            }
        });
    }
    /**
     * Fraction of pixels (every second one) where a channel differs by more than the threshold (40 of 255), in the
     * outer 30 % on either side of the picture: the portal in the middle shows another world.
     */
    private static double changedBesidePortal(NativeImage a, NativeImage b) {
        return changedBesidePortal(a, b, 40);
    }

    /** With the scene held still two pictures are equal, so faint shadows (Bliss: up to 27 of 255) can count. */
    private static final int STILL_THRESHOLD = 8;

    private static double changedBesidePortal(NativeImage a, NativeImage b, int threshold) {
        long changed = 0;
        long total = 0;
        int w = Math.min(a.getWidth(), b.getWidth());
        int h = Math.min(a.getHeight(), b.getHeight());
        for (int y = 0; y < h; y += 2) {
            for (int x = 0; x < w; x += 2) {
                if (x > w * 3 / 10 && x < w * 7 / 10) {
                    continue;
                }
                int p = a.getPixelRGBA(x, y);
                int q = b.getPixelRGBA(x, y);
                for (int shift = 0; shift < 24; shift += 8) {
                    if (Math.abs((p >> shift & 0xFF) - (q >> shift & 0xFF)) > threshold) {
                        changed++;
                        break;
                    }
                }
                total++;
            }
        }
        return total == 0 ? 0.0 : (double) changed / total;
    }

    /** -PshowPack is a path: only its file name says which pack it is. */
    private static boolean showsComplementary() {
        return new java.io.File(System.getProperty("aetherion.showPack", "")).getName().startsWith("Complementary");
    }

    private void verifyRealPack(Minecraft minecraft) {
        String name = System.getProperty("aetherion.showPack", "");
        check.accept("real pack: running (" + PackPipelines.describe() + ")", PackPipelines.isActive());
        List<String> failures = PackPipelines.geometryFailures();
        check.accept("real pack: geometry programs compiled, none failed (" + PackPipelines.geometryCompiled() + ", "
                + failures + ")", PackPipelines.geometryCompiled() > 0 && failures.isEmpty());
        // The images a pack ships (Complementary: water normals and clouds from cloud-water.png, noise.png).
        int[] images = PackPipelines.packTextures();
        check.accept(String.format(Locale.ROOT, "real pack: its own textures are loaded and sampled (%d declared, %d images uploaded, %d samplers)",
                images[0], images[1], images[2]), showsComplementary()
                ? images[1] >= 2 && images[2] > 0 : images[0] == 0 || images[2] > 0);
        int[] stats = PackPipelines.shadowStats();
        check.accept(String.format(Locale.ROOT, "real pack: shadow pass runs (%d passes, %d commands, %d² map)", stats[0],
                stats[1], PackPipelines.shadowResolution()), stats[0] > 0 && stats[1] > 0);
        int errors = PackPipelines.glErrors - realGlErrors;
        check.accept("real pack: no OpenGL errors (" + errors + ")", errors == 0);
        Screenshot.grab(minecraft.gameDirectory, "aetherion_realpack.png", minecraft.getMainRenderTarget(), m -> {
        });
        LOGGER.info("[Aetherion self-test] real pack {}: screenshot run/screenshots/aetherion_realpack.png", name);
    }

    /**
     * Noon with the daylight cycle stopped: frames are compared across seconds, and at dawn or dusk
     * the light changes faster than the comparisons allow. Restored with the old time by {@link #restore}.
     */
    private void pinTime(Minecraft minecraft) {
        MinecraftServer server = minecraft.getSingleplayerServer();
        if (server == null) {
            return;
        }
        ResourceKey<Level> dimension = minecraft.level.dimension();
        server.execute(() -> {
            ServerLevel level = server.getLevel(dimension);
            if (level == null) {
                return;
            }
            savedDayTime = level.getDayTime();
            savedDaylightCycle = level.getGameRules().getBoolean(GameRules.RULE_DAYLIGHT);
            level.getGameRules().getRule(GameRules.RULE_DAYLIGHT).set(false, server);
            level.setDayTime(6000L);
        });
    }

    private int starDrawsBefore;
    private int roundShadowsBefore;

    private static void setDayTime(Minecraft minecraft, long time) {
        MinecraftServer server = minecraft.getSingleplayerServer();
        if (server == null || minecraft.level == null) {
            return;
        }
        ResourceKey<Level> dimension = minecraft.level.dimension();
        server.execute(() -> {
            ServerLevel level = server.getLevel(dimension);
            if (level != null) {
                level.setDayTime(time);
            }
        });
    }

    private void unpinTime(Minecraft minecraft) {
        MinecraftServer server = minecraft.getSingleplayerServer();
        long dayTime = savedDayTime;
        if (server == null || dayTime < 0 || minecraft.level == null) {
            return;
        }
        savedDayTime = -1L;
        boolean cycle = savedDaylightCycle;
        ResourceKey<Level> dimension = minecraft.level.dimension();
        server.execute(() -> {
            ServerLevel level = server.getLevel(dimension);
            if (level != null) {
                level.getGameRules().getRule(GameRules.RULE_DAYLIGHT).set(cycle, server);
                level.setDayTime(dayTime);
            }
        });
    }

    private void restore(Minecraft minecraft) {
        if (com.NiceMan9018.AetherionCore.aetherion_core.shader.uniform.UniformValues.holdClockForTest) {
            holdStill(minecraft, false);
        }
        restoreShadowLimits();
        removeAlphaProps(minecraft);
        if (savedRenderScale >= 0) {
            AetherionConfig.setShaderRenderScale(savedRenderScale);
            savedRenderScale = -1;
        }
        unpinTime(minecraft);
        minecraft.options.hideGui = savedHideGui;
        restoreTerrainRenderer();
        minecraft.options.pauseOnLostFocus = savedPause;
        if (savedClouds != null) {
            minecraft.options.cloudStatus().set(savedClouds);
            savedClouds = null;
        }
        pinnedPos = null;
        DebugViewports.close();
    }

    private void pin(Minecraft minecraft) {
        if (pinnedPos == null) {
            return;
        }
        var player = minecraft.player;
        player.setPos(pinnedPos);
        player.xo = player.xOld = pinnedPos.x;
        player.yo = player.yOld = pinnedPos.y;
        player.zo = player.zOld = pinnedPos.z;
        player.setDeltaMovement(Vec3.ZERO);
        player.setYRot(pinnedYaw);
        player.yRotO = pinnedYaw;
        player.setYHeadRot(pinnedYaw);
        player.yHeadRotO = pinnedYaw;
        player.setXRot(0.0F);
        player.xRotO = 0.0F;
    }

    @Nullable
    private RenderWorldContext context() {
        for (RenderWorldContext context : WorldContextManager.get().secondaries()) {
            if (context.level().dimension() == target) {
                return context;
            }
        }
        return null;
    }

    private void next(Step next) {
        step = next;
        ticks = 0;
        idleTicks = 0;
    }
}
