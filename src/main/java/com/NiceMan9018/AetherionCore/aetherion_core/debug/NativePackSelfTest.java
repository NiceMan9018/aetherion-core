package com.NiceMan9018.AetherionCore.aetherion_core.debug;

import com.NiceMan9018.AetherionCore.aetherion_core.chunk.TerrainRenderer;
import com.NiceMan9018.AetherionCore.aetherion_core.client.gui.options.AetherionOptionsScreen;
import com.NiceMan9018.AetherionCore.aetherion_core.AetherionConfig;
import com.NiceMan9018.AetherionCore.aetherion_core.nativepack.NativePack;
import com.NiceMan9018.AetherionCore.aetherion_core.nativepack.NativePacks;
import com.NiceMan9018.AetherionCore.aetherion_core.nativepack.PackManifest;
import com.NiceMan9018.AetherionCore.aetherion_core.portal.PortalRenderer;
import com.NiceMan9018.AetherionCore.aetherion_core.shader.ShaderPackManager;
import com.NiceMan9018.AetherionCore.aetherion_core.shader.pipeline.PackPipelines;
import com.NiceMan9018.AetherionCore.aetherion_core.shader.pipeline.RenderScale;
import com.NiceMan9018.AetherionCore.aetherion_core.world.RenderWorldContext;
import com.NiceMan9018.AetherionCore.aetherion_core.world.WorldContextManager;
import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.logging.LogUtils;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.BiConsumer;
import java.util.stream.Stream;
import net.minecraft.SharedConstants;
import net.minecraft.client.GraphicsStatus;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;

/**
 * Packs in Aetherion's own format, with Overclocked: both modes chosen in the menu, worlds behind portals, every hour of
 * the day without invalid numbers in a target, half the render scale, a pack in the OptiFine format before and after it,
 * a pack that does not compile, and the game's own picture again once it is off.
 */
final class NativePackSelfTest {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final String PACK = "Overclocked";
    private static final String BROKEN = "aetherion-selftest-broken";
    /** Frames before a pack is looked at: the shadow map drawn least often has its turn every eighth. */
    private static final int FRAMES = 40;
    private static final int[] TIMES = {1000, 6000, 9500, 12500, 14000, 18000, 23000};

    private enum Step { SETUP, PLAIN, MODE, SETTINGS, CHANGED, LOWEST, HIGHEST, RESET, PORTAL, FABULOUS, CLOSED, REMADE, DAY, SCALED, OTHER, BACK, BROKEN, NEWER, OFF }

    /**
     * A portal 2 blocks ahead. One that leads to where it stands is the strictest test there is: the world behind it is the
     * one before it, so it may not show at all.
     */
    private enum Portal {
        SAME("a portal to where it stands", Level.OVERWORLD, false),
        THROUGH("the same with the camera through it", Level.OVERWORLD, true),
        NETHER("a portal to the Nether", Level.NETHER, false),
        TWO("beside one to the Nether, a portal to where it stands", Level.OVERWORLD, false);

        final String what;
        final ResourceKey<Level> target;
        final boolean through;

        Portal(String what, ResourceKey<Level> target, boolean through) {
            this.what = what;
            this.target = target;
            this.through = through;
        }
    }

    /** {@code -PnativeTest=portals}: nothing but worlds behind portals, in half the time. */
    private static final boolean PORTALS_ONLY = "portals".equals(System.getProperty("aetherion.nativeTest"));

    private final BiConsumer<String, Boolean> check;
    private Step step = Step.SETUP;
    private int ticks;
    private int idle;
    private List<String> modes = List.of();
    private int mode;
    private Vec3 place;
    private float yaw;
    private long time = 6000L;
    private NativeImage plain;
    private NativeImage packed;
    private final Map<String, Integer> invalid = new TreeMap<>();
    private int framesBefore;
    /** The pack's settings while they are open. */
    private AetherionOptionsScreen settings;
    private int passesBefore;
    /** The time of day the last tick set, and by how much it was another one a tick later. */
    private long heldTime = -1;
    private volatile long savedServerTime = -1;
    private volatile boolean savedCycle;
    private final Map<Long, Integer> strayTimes = new TreeMap<>();
    /** The terrain before the settings changed: whatever builds all chunks again makes a new one. */
    private TerrainRenderer terrainBefore;
    private int errorsBefore;
    private int scaledBefore;
    private Portal portal;
    private int farBefore;
    private int portalErrorsBefore;
    private int farIdleTicks;
    private NativeImage throughPortals;
    private GraphicsStatus savedGraphics;
    /** The world behind the portal is there, with all its chunks. */
    private boolean farThere;
    private boolean savedHideGui;
    private boolean savedPause;
    private int savedScale;

    NativePackSelfTest(BiConsumer<String, Boolean> check) {
        this.check = check;
    }

    /** Once per client tick; true when done. */
    boolean tick(Minecraft minecraft) {
        ticks++;
        if (minecraft.screen != null && step != Step.SETTINGS) {
            minecraft.setScreen(null);
        }
        if (place != null) {
            holdView(minecraft);
        }
        TerrainRenderer terrain = TerrainRenderer.primary();
        idle = terrain != null && terrain.isIdle() && terrain.pendingBuilds() == 0 ? idle + 1 : 0;
        boolean settled = ticks > 25 && idle >= 10 || ticks > 600;
        switch (step) {
            case SETUP -> {
                savedHideGui = minecraft.options.hideGui;
                savedPause = minecraft.options.pauseOnLostFocus;
                savedScale = AetherionConfig.shaderRenderScale;
                savedGraphics = minecraft.options.graphicsMode().get();
                minecraft.options.hideGui = true;
                minecraft.options.pauseOnLostFocus = false;
                AetherionConfig.setShaderRenderScale(100);
                place = minecraft.player.position();
                yaw = minecraft.player.getYRot();
                PackSelfTest.holdStill(minecraft, true);
                holdServerTime(minecraft, true);
                modes = ShaderPackManager.available().stream().filter(name -> name.startsWith(PACK + "#")).toList();
                List<String> names = modes.stream().map(ShaderPackManager::displayName).toList();
                boolean listed = names.equals(List.of("Overclocked Horizons", "Overclocked Similarities"));
                check.accept("own format: both modes are listed by name (" + names + ")", listed);
                if (!listed) {
                    return finish(minecraft);
                }
                next(Step.PLAIN);
            }
            case PLAIN -> {
                if (settled) {
                    plain = shot(minecraft);
                    choose(minecraft);
                }
            }
            case MODE -> {
                if (NativePacks.framesRun >= framesBefore + FRAMES && settled || ticks > 800) {
                    verifyMode(minecraft);
                    Boolean instancing = ModCompatSelfTest.flywheelBackendOn();
                    if (instancing != null) {
                        check.accept(name() + ": Flywheel's instancing is off while the pack draws the world (backend on: "
                                + instancing + ")", !instancing);
                    }
                    if (PORTALS_ONLY) {
                        openPortal(minecraft, Portal.SAME);
                        return false;
                    }
                    settings = PackSelfTest.openPackSettings(minecraft);
                    next(Step.SETTINGS);
                }
            }
            case SETTINGS -> {
                if (ticks < 8) {
                    return false;
                }
                Screenshot.grab(minecraft.gameDirectory, "overclocked_settings.png", minecraft.getMainRenderTarget(), message -> {
                });
                terrainBefore = terrain;
                framesBefore = NativePacks.framesRun;
                passesBefore = passes();
                boolean clicked = settings != null && settings.clickOption("pack:CORNER_SHADOWS") && settings.clickOption("pack:CLOUDS")
                        && settings.isPending("pack:CLOUDS");
                check.accept(name() + ": its settings open, and two are switched off", clicked);
                if (settings != null) {
                    settings.clickDone();
                }
                settings = null;
                next(Step.CHANGED);
            }
            case CHANGED -> {
                if (NativePacks.framesRun >= framesBefore + FRAMES && ticks > 40 || ticks > 800) {
                    NativePack now = NativePacks.current();
                    NativeImage changed = shot(minecraft);
                    double off = PackSelfTest.meanDifference(packed, changed);
                    changed.close();
                    check.accept(String.format(Locale.ROOT, "%s: runs with them off (%d passes, %d before; the picture changes by %.1f)", name(),
                            passes(), passesBefore, off), now != null && "0".equals(now.defines().get("CLOUDS"))
                            && "0".equals(now.defines().get("CORNER_SHADOWS")) && passes() == passesBefore - 2 && off > 0.5
                            && NativePacks.glErrors == errorsBefore);
                    check.accept(name() + ": the chunks are not built again for that", terrain != null && terrain == terrainBefore);
                    terrainBefore = null;
                    setAll(option -> option.values().getFirst());
                    next(Step.LOWEST);
                }
            }
            case LOWEST, HIGHEST -> {
                if (NativePacks.framesRun >= framesBefore + FRAMES && ticks > 20 || ticks > 800) {
                    boolean lowest = step == Step.LOWEST;
                    NativePack now = NativePacks.current();
                    boolean set = now != null && now.manifest().options().stream()
                            .allMatch(option -> now.valueOf(option).equals(lowest ? option.values().getFirst() : option.values().getLast()));
                    check.accept(name() + ": runs with every setting at its " + (lowest ? "first" : "last") + " value (" + NativePacks.describe() + ", all set: " + set + ", "
                                    + (NativePacks.framesRun - framesBefore) + " frames, " + (NativePacks.glErrors - errorsBefore) + " errors, "
                                    + NativePacks.invalidValues() + " invalid)",
                            set && NativePacks.describe() != null && NativePacks.framesRun >= framesBefore + FRAMES
                                    && NativePacks.glErrors == errorsBefore && NativePacks.invalidValues().isEmpty());
                    setAll(lowest ? option -> option.values().getLast() : now::defaultOf);
                    next(lowest ? Step.HIGHEST : Step.RESET);
                }
            }
            case RESET -> {
                if (NativePacks.framesRun >= framesBefore + FRAMES && ticks > 40 || ticks > 800) {
                    NativeImage again = shot(minecraft);
                    double off = PackSelfTest.meanDifference(packed, again);
                    if (off >= 1.5) {
                        write(minecraft, packed, "overclocked_before.png");
                        write(minecraft, again, "overclocked_reset.png");
                    }
                    again.close();
                    check.accept(String.format(Locale.ROOT, "%s: the settings are reset (%d passes, the picture is off by %.2f)", name(), passes(), off),
                            passes() == passesBefore && off < 1.5);
                    openPortal(minecraft, Portal.SAME);
                }
            }
            case PORTAL -> {
                if (!farThere && ticks <= 800) {
                    farThere = farIdle();
                    framesBefore = NativePacks.framesRun;
                    farBefore = NativePacks.farWorldsDrawn;
                } else if (NativePacks.framesRun >= framesBefore + FRAMES || ticks > 1000) {
                    verifyPortal(minecraft);
                    framesBefore = NativePacks.framesRun;
                    if (portal != Portal.TWO) {
                        openPortal(minecraft, Portal.values()[portal.ordinal() + 1]);
                    } else if (mode < modes.size() - 1) {
                        DebugViewports.close();
                        next(Step.CLOSED);
                    } else {
                        graphics(minecraft, GraphicsStatus.FABULOUS);
                        next(Step.FABULOUS);
                    }
                }
            }
            case FABULOUS -> {
                if (NativePacks.framesRun >= framesBefore + FRAMES || ticks > 400) {
                    NativeImage fabulous = shot(minecraft);
                    double off = PackSelfTest.meanDifference(throughPortals, fabulous);
                    write(minecraft, fabulous, "overclocked_portal_fabulous.png");
                    fabulous.close();
                    check.accept(String.format(Locale.ROOT, "%s: the same picture with Fabulous graphics, two portals in it (off by %.2f; %d errors)", name(),
                                    off, NativePacks.glErrors - errorsBefore),
                            Minecraft.useShaderTransparency() && off < 0.5 && NativePacks.describe() != null && NativePacks.glErrors == errorsBefore);
                    graphics(minecraft, savedGraphics);
                    DebugViewports.close();
                    framesBefore = NativePacks.framesRun;
                    next(Step.CLOSED);
                }
            }
            case CLOSED -> {
                if (NativePacks.framesRun >= framesBefore + FRAMES || ticks > 400) {
                    NativeImage again = shot(minecraft);
                    double off = PackSelfTest.meanDifference(packed, again);
                    again.close();
                    check.accept(String.format(Locale.ROOT, "%s: nothing is left of the portals once they are closed (off by %.2f)", name(), off), off < 1.5);
                    int before = remakeFramebuffer(minecraft);
                    check.accept(String.format("%s: lets go of the old depth buffer when the game makes its framebuffer again (%d, now %d)", name(),
                            before, minecraft.getMainRenderTarget().getDepthTextureId()), !NativePacks.holdsDepth(before));
                    framesBefore = NativePacks.framesRun;
                    next(Step.REMADE);
                }
            }
            case REMADE -> {
                if (NativePacks.framesRun >= framesBefore + FRAMES || ticks > 400) {
                    NativeImage again = shot(minecraft);
                    double off = PackSelfTest.meanDifference(packed, again);
                    write(minecraft, again, "overclocked_remade_" + mode + ".png");
                    again.close();
                    check.accept(String.format(Locale.ROOT, "%s: the same picture with the game's new framebuffer (off by %.2f)", name(), off), off < 1.5);
                    check.accept(name() + ": nothing had to wait for its program (" + NativePacks.programsMissed() + ")", NativePacks.programsMissed() == 0);
                    invalid.clear();
                    if (PORTALS_ONLY) {
                        nextMode(minecraft);
                    } else {
                        next(Step.DAY);
                    }
                }
            }
            case DAY -> {
                int hour = ticks / 4;
                if (ticks % 4 == 3) {
                    NativePacks.invalidValues().forEach((target, count) -> invalid.merge(target + " at " + time, count, Integer::sum));
                }
                if (hour < TIMES.length) {
                    time = TIMES[hour];
                } else {
                    time = 6000L;
                    check.accept(name() + ": no invalid numbers in any target, all day long " + invalid, invalid.isEmpty());
                    nextMode(minecraft);
                }
            }
            case SCALED -> {
                if (!farThere && ticks <= 400) {
                    farThere = farIdle();
                    framesBefore = NativePacks.framesRun;
                    farBefore = NativePacks.farWorldsDrawn;
                    return false;
                } else if (NativePacks.framesRun < framesBefore + FRAMES && ticks <= 500) {
                    return false;
                }
                NativeImage half = shot(minecraft);
                double off = PackSelfTest.meanDifference(packed, half);
                int drawn = NativePacks.farWorldsDrawn - farBefore;
                check.accept(String.format(Locale.ROOT, "own format: the same picture at half the render scale, with a portal to where it stands"
                                + " (off by %.1f; %d frames, %d of the world behind it, %d errors)",
                        off, RenderScale.framesScaled - scaledBefore, drawn, NativePacks.glErrors - errorsBefore),
                        off < 8.0 && RenderScale.framesScaled > scaledBefore && drawn >= FRAMES && NativePacks.glErrors == errorsBefore);
                half.close();
                DebugViewports.close();
                AetherionConfig.setShaderRenderScale(100);
                if (PORTALS_ONLY) {
                    ShaderPackManager.disable();
                    next(Step.OFF);
                    return false;
                }
                framesBefore = PackPipelines.framesRun;
                try {
                    ShaderPackManager.select(PackSelfTest.installGbuffersTestPack(), message -> LOGGER.info("[Aetherion self-test] {}", message));
                } catch (IOException e) {
                    check.accept("own format: test pack installed (" + e + ")", false);
                }
                next(Step.OTHER);
            }
            case OTHER -> {
                if (ShaderPackManager.current() != null && PackPipelines.framesRun >= framesBefore + 5 && settled || ticks > 800) {
                    check.accept("own format: gives way to a pack in the OptiFine format (" + ShaderPackManager.currentName() + ")",
                            ShaderPackManager.current() != null && PackPipelines.framesRun >= framesBefore + 5
                                    && NativePacks.current() == null && NativePacks.describe() == null);
                    int before = minecraft.getMainRenderTarget().getDepthTextureId();
                    boolean held = PackPipelines.holdsDepth(before);
                    remakeFramebuffer(minecraft);
                    check.accept("own format: a pack in the OptiFine format lets go of the old depth buffer, too", held && !PackPipelines.holdsDepth(before));
                    mode = modes.size() - 1;
                    choose(minecraft);
                    step = Step.BACK;
                }
            }
            case BACK -> {
                if (NativePacks.framesRun >= framesBefore + FRAMES && settled || ticks > 800) {
                    NativeImage again = shot(minecraft);
                    double off = PackSelfTest.meanDifference(packed, again);
                    check.accept(String.format(Locale.ROOT, "own format: and back, with the picture from before (off by %.2f)", off),
                            ShaderPackManager.current() == null && NativePacks.describe() != null && !PackPipelines.isActive() && off < 1.5);
                    again.close();
                    try {
                        installBroken();
                        ShaderPackManager.select(BROKEN, message -> LOGGER.info("[Aetherion self-test] {}", message));
                    } catch (IOException e) {
                        check.accept("own format: broken pack installed (" + e + ")", false);
                    }
                    next(Step.BROKEN);
                }
            }
            case BROKEN -> {
                if (settled) {
                    check.accept("own format: a pack that does not compile is switched off (" + ShaderPackManager.currentName() + ")",
                            BROKEN.equals(ShaderPackManager.currentName()) && !NativePacks.isActive() && NativePacks.describe() == null);
                    likeWithout(minecraft, "a pack that does not compile leaves the game's own picture");
                    ShaderPackManager.disable();
                    try {
                        Path manifest = ShaderPackManager.directory().resolve(BROKEN).resolve("aetherion.pack.json");
                        Files.writeString(manifest, Files.readString(manifest).replaceFirst("\"format\": \\d+", "\"format\": 99"));
                        ShaderPackManager.select(BROKEN, message -> newer = message);
                    } catch (IOException e) {
                        check.accept("own format: pack for a later version installed (" + e + ")", false);
                    }
                    next(Step.NEWER);
                }
            }
            case NEWER -> {
                if (settled && newer != null || ticks > 800) {
                    check.accept("own format: a pack for a later version says so (" + newer + ")", ShaderPackManager.currentName() == null
                            && newer != null && newer.equals(BROKEN + " needs a newer version of Aetherion."));
                    next(Step.OFF);
                }
            }
            case OFF -> {
                if (settled) {
                    check.accept("own format: the time of day stood still for the pictures (moved by, times: " + strayTimes + ")",
                            strayTimes.keySet().stream().allMatch(moved -> Math.abs(moved) <= 1));
                    check.accept("own format: off", ShaderPackManager.currentName() == null && !NativePacks.isActive());
                    Boolean instancingAfter = ModCompatSelfTest.flywheelBackendOn();
                    if (instancingAfter != null) {
                        check.accept("own format: Flywheel's instancing is back on after the pack (backend on: " + instancingAfter + ")",
                                instancingAfter);
                    }
                    likeWithout(minecraft, "the game's own picture is back without the pack");
                    return finish(minecraft);
                }
            }
        }
        return false;
    }

    /** The other mode, or after the last one a portal at half the render scale. */
    private void nextMode(Minecraft minecraft) {
        if (++mode < modes.size()) {
            choose(minecraft);
        } else {
            scaledBefore = RenderScale.framesScaled;
            openPortal(minecraft, Portal.SAME);
            AetherionConfig.setShaderRenderScale(50);
            next(Step.SCALED);
        }
    }

    private void openPortal(Minecraft minecraft, Portal opened) {
        portal = opened;
        farThere = false;
        farIdleTicks = 0;
        errorsBefore = NativePacks.glErrors;
        portalErrorsBefore = PortalRenderer.glErrors;
        // One ring more than is drawn, as for the player's world: there the view ends where the player's does.
        int here = minecraft.options.getEffectiveRenderDistance() + 1;
        if (opened == Portal.TWO) {
            DebugViewports.openTwo(Level.NETHER, 6, Level.OVERWORLD, here);
        } else {
            DebugViewports.open(opened.target, opened.target == Level.OVERWORLD ? here : 6, opened.through);
        }
        next(Step.PORTAL);
    }

    private boolean farIdle() {
        farIdleTicks = DebugViewports.ready() ? farIdleTicks + 1 : 0;
        return ticks > 20 && farIdleTicks >= 10;
    }

    static void graphics(Minecraft minecraft, GraphicsStatus status) {
        minecraft.options.graphicsMode().set(status);
        minecraft.levelRenderer.graphicsChanged();
    }

    /** It covers the middle of the picture, 30 to 70 % of the width at 16:9; two of them stand on either side of the middle. */
    private void verifyPortal(Minecraft minecraft) {
        NativeImage now = shot(minecraft);
        write(minecraft, now, "overclocked_portal_" + portal.name().toLowerCase(Locale.ROOT) + "_" + mode + ".png");
        write(minecraft, packed, "overclocked_portal_none_" + mode + ".png");
        int w = now.getWidth();
        int h = now.getHeight();
        boolean two = portal == Portal.TWO;
        double inside = PackSelfTest.meanDifference(packed, now, w * (two ? 54 : 35) / 100, h * 5 / 100, w * 65 / 100, h * 65 / 100, false);
        double nether = two ? PackSelfTest.meanDifference(packed, now, w * 32 / 100, h * 5 / 100, w * 46 / 100, h * 65 / 100, false) : inside;
        // Below stands a block of glass in front of the portal. It mirrors the portal's surface, as if there was a picture on it.
        // Between the portal and a camera that is through it, it is missing: nothing there is ever drawn over the opening.
        double glass = portal.through ? 0.0 : PackSelfTest.meanDifference(packed, now, w * (two ? 54 : 35) / 100, h * 65 / 100, w * 65 / 100, h * 95 / 100, false);
        double beside = Math.max(PackSelfTest.meanDifference(packed, now, 0, 0, w * 20 / 100, h, false),
                PackSelfTest.meanDifference(packed, now, w * 80 / 100, 0, w, h, false));
        double foot = PackSelfTest.meanDifference(packed, now, w * 35 / 100, h * 97 / 100, w * 65 / 100, h, false);
        if (throughPortals != null) {
            throughPortals.close();
        }
        throughPortals = now;
        int drawn = NativePacks.farWorldsDrawn - farBefore;
        boolean same = portal.target == Level.OVERWORLD;
        check.accept(String.format(Locale.ROOT, "%s: %s %s (off by %.2f in it, %.2f in the glass before it, %.2f beside it, %.2f at its foot)",
                        name(), portal.what, same ? "cannot be seen" : "shows another world", inside, glass, beside, foot),
                // The light of the Nether shines out of a portal to it: on the ground, the glass and a little beside it. Seen
                // through the other one, which has only its own opening, it is missing.
                farThere && (portal == Portal.SAME || portal.through ? beside < 1.0 && foot < 1.0 : beside < 4.0 && foot < 30.0)
                        && (same ? inside < (two ? 4.0 : 1.0) && glass < (two ? 30.0 : 8.0) : inside > 8.0) && (!two || nether > 8.0));
        List<Long> times = WorldContextManager.get().secondaries().stream().map(context -> context.level().getDayTime()).toList();
        check.accept(name() + ": " + portal.what + ": the sun stands still there too, as on the server (" + times + ")",
                !times.isEmpty() && times.stream().allMatch(there -> there == time));
        Map<String, Integer> wrong = NativePacks.invalidValues();
        check.accept(name() + ": " + portal.what + ": drawn by the pack (" + drawn + " frames), no OpenGL errors ("
                        + (NativePacks.glErrors - errorsBefore) + ", " + (PortalRenderer.glErrors - portalErrorsBefore) + "), no invalid numbers " + wrong,
                drawn >= (two ? 2 : 1) * FRAMES && NativePacks.describe() != null && NativePacks.glErrors == errorsBefore
                        && PortalRenderer.glErrors == portalErrorsBefore && wrong.isEmpty());
    }

    private void setAll(java.util.function.Function<PackManifest.Option, String> chosen) {
        framesBefore = NativePacks.framesRun;
        Map<String, String> values = new TreeMap<>();
        for (PackManifest.Option option : NativePacks.current().manifest().options()) {
            values.put(option.name(), chosen.apply(option));
        }
        try {
            ShaderPackManager.setNativeOptions(values, message -> LOGGER.info("[Aetherion self-test] {}", message));
        } catch (IOException e) {
            check.accept(name() + ": settings changed (" + e + ")", false);
        }
    }

    private static void write(Minecraft minecraft, NativeImage image, String name) {
        try {
            image.writeToFile(minecraft.gameDirectory.toPath().resolve("screenshots").resolve(name));
        } catch (IOException e) {
            LOGGER.warn("[Aetherion self-test] could not write {}", name, e);
        }
    }

    /** As the pack describes itself: "22 passes, ..." */
    private static int passes() {
        String text = NativePacks.describe();
        var found = text == null ? null : java.util.regex.Pattern.compile("(\\d+) passes").matcher(text);
        return found != null && found.find() ? Integer.parseInt(found.group(1)) : -1;
    }

    private String name() {
        return ShaderPackManager.displayName(modes.get(mode));
    }

    private void choose(Minecraft minecraft) {
        framesBefore = NativePacks.framesRun;
        errorsBefore = NativePacks.glErrors;
        check.accept(name() + ": chosen in the menu", PackSelfTest.chooseInMenu(minecraft, "shader_pack:" + modes.get(mode)));
        next(Step.MODE);
    }

    private void verifyMode(Minecraft minecraft) {
        String name = name();
        check.accept(name + ": runs (" + NativePacks.describe() + ")", NativePacks.describe() != null
                && NativePacks.current().id().equals(modes.get(mode)) && modes.get(mode).equals(ShaderPackManager.currentName()));
        check.accept(name + ": no OpenGL errors (" + (NativePacks.glErrors - errorsBefore) + ")", NativePacks.glErrors == errorsBefore);
        int[] maps = NativePacks.drawnShadowMaps();
        check.accept(name + ": every shadow map is drawn, the wide ones less often (" + Arrays.toString(maps) + ")",
                maps != null && maps.length == 3 && maps[2] > 0 && maps[0] > maps[1] && maps[1] >= maps[2]);
        TerrainRenderer terrain = TerrainRenderer.primary();
        check.accept(name + ": terrain keeps its small vertices", terrain != null && !terrain.extendedVertices());
        if (packed != null) {
            packed.close();
        }
        packed = shot(minecraft);
        double change = PackSelfTest.meanDifference(plain, packed);
        long sum = 0;
        long black = 0;
        long pixels = (long) packed.getWidth() * packed.getHeight();
        for (int y = 0; y < packed.getHeight(); y++) {
            for (int x = 0; x < packed.getWidth(); x++) {
                int color = packed.getPixelRGBA(x, y) & 0xFFFFFF;
                sum += (color & 0xFF) + (color >> 8 & 0xFF) + (color >> 16 & 0xFF);
                black += color == 0 ? 1 : 0;
            }
        }
        double brightness = sum / 3.0 / pixels;
        double blackShare = 100.0 * black / pixels;
        check.accept(String.format(Locale.ROOT, "%s: a lit picture (brightness %.0f, %.2f %% black, %.0f away from the game's own)", name, brightness,
                blackShare, change), brightness > 50.0 && brightness < 210.0 && blackShare < 0.1 && change > 5.0);
    }

    /** Below the horizon: clouds move, whatever else stands still. */
    private void likeWithout(Minecraft minecraft, String what) {
        NativeImage now = shot(minecraft);
        int w = plain.getWidth();
        int h = plain.getHeight();
        boolean sameSize = now.getWidth() == w && now.getHeight() == h;
        double off = sameSize ? PackSelfTest.meanDifference(plain, now, 0, h * 55 / 100, w, h * 95 / 100, false) : 255.0;
        check.accept(String.format(Locale.ROOT, "own format: %s (off by %.2f)", what, off), off < 1.0);
        now.close();
    }

    /** Overclocked with a mistake in one shader. */
    private String newer;

    private static void installBroken() throws IOException {
        Path from = ShaderPackManager.directory().resolve(PACK);
        Path to = ShaderPackManager.directory().resolve(BROKEN);
        try (Stream<Path> files = Files.walk(from)) {
            for (Path file : (Iterable<Path>) files::iterator) {
                Path target = to.resolve(from.relativize(file).toString());
                if (Files.isDirectory(file)) {
                    Files.createDirectories(target);
                } else {
                    Files.writeString(target, Files.readString(file).replace("void main() {", "void main() {\n    noSuchThing = 1.0;"));
                }
            }
        }
    }

    private static void removeBroken() {
        Path folder = ShaderPackManager.directory().resolve(BROKEN);
        if (!Files.isDirectory(folder)) {
            return;
        }
        try (Stream<Path> files = Files.walk(folder)) {
            for (Path file : files.sorted(java.util.Comparator.reverseOrder()).toList()) {
                Files.delete(file);
            }
        } catch (IOException e) {
            LOGGER.warn("[Aetherion self-test] could not delete {}", folder, e);
        }
    }

    private void holdView(Minecraft minecraft) {
        var player = minecraft.player;
        player.setPos(place);
        player.xo = player.xOld = place.x;
        player.yo = player.yOld = place.y;
        player.zo = player.zOld = place.z;
        player.setDeltaMovement(Vec3.ZERO);
        player.setYRot(yaw);
        player.yRotO = yaw;
        player.setXRot(4.0F);
        player.xRotO = 4.0F;
        long now = minecraft.level.getDayTime();
        if (heldTime >= 0 && now != heldTime && step != Step.PLAIN && step != Step.DAY) {
            strayTimes.merge(now - heldTime, 1, Integer::sum);
        }
        minecraft.level.setDayTime(time);
        heldTime = time;
    }

    /** The server sends its time of day once a second: it has to be this stage's, or some frames have another sun. */
    private void holdServerTime(Minecraft minecraft, boolean hold) {
        var server = minecraft.getSingleplayerServer();
        if (server == null) {
            return;
        }
        server.execute(() -> {
            var level = server.overworld();
            var cycle = level.getGameRules().getRule(net.minecraft.world.level.GameRules.RULE_DAYLIGHT);
            if (hold) {
                savedServerTime = level.getDayTime();
                savedCycle = cycle.get();
                cycle.set(false, server);
                level.setDayTime(time);
            } else if (savedServerTime >= 0) {
                cycle.set(savedCycle, server);
                level.setDayTime(savedServerTime);
            }
        });
    }

    /**
     * As for another size of the GUI: the game deletes its framebuffer and makes one of the same size. Outside a development
     * environment its textures usually get the same numbers again, so that is how it is done here too.
     *
     * @return the depth buffer until now
     */
    static int remakeFramebuffer(Minecraft minecraft) {
        RenderTarget main = minecraft.getMainRenderTarget();
        int depth = main.getDepthTextureId();
        boolean randomNumbers = SharedConstants.IS_RUNNING_IN_IDE;
        SharedConstants.IS_RUNNING_IN_IDE = false;
        try {
            main.resize(main.width, main.height, Minecraft.ON_OSX);
        } finally {
            SharedConstants.IS_RUNNING_IN_IDE = randomNumbers;
        }
        return depth;
    }

    private static NativeImage shot(Minecraft minecraft) {
        return Screenshot.takeScreenshot(minecraft.getMainRenderTarget());
    }

    private void next(Step next) {
        step = next;
        ticks = 0;
        idle = 0;
    }

    private boolean finish(Minecraft minecraft) {
        DebugViewports.close();
        if (ShaderPackManager.currentName() != null) {
            ShaderPackManager.disable();
        }
        removeBroken();
        for (NativeImage image : new NativeImage[] {plain, packed, throughPortals}) {
            if (image != null) {
                image.close();
            }
        }
        AetherionConfig.setShaderRenderScale(savedScale);
        if (minecraft.options.graphicsMode().get() != savedGraphics) {
            graphics(minecraft, savedGraphics);
        }
        holdServerTime(minecraft, false);
        PackSelfTest.holdStill(minecraft, false);
        minecraft.options.hideGui = savedHideGui;
        minecraft.options.pauseOnLostFocus = savedPause;
        return true;
    }
}
