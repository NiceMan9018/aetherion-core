package com.NiceMan9018.AetherionCore.aetherion_core.debug;

import com.NiceMan9018.AetherionCore.aetherion_core.AetherionConfig;
import com.NiceMan9018.AetherionCore.aetherion_core.compat.dh.DhBridge;
import com.NiceMan9018.AetherionCore.aetherion_core.compat.dh.DhCompat;
import com.NiceMan9018.AetherionCore.aetherion_core.shader.ShaderPackManager;
import com.NiceMan9018.AetherionCore.aetherion_core.shader.pipeline.PackPipelines;
import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.logging.LogUtils;
import com.seibel.distanthorizons.api.DhApi;
import com.seibel.distanthorizons.api.enums.rendering.EDhApiBlockMaterial;
import com.seibel.distanthorizons.api.interfaces.config.client.IDhApiGraphicsConfig;
import com.seibel.distanthorizons.api.interfaces.render.IDhApiRenderableBoxGroup;
import com.seibel.distanthorizons.api.objects.math.DhApiVec3d;
import com.seibel.distanthorizons.api.objects.render.DhApiRenderableBox;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.function.BiConsumer;
import javax.annotation.Nullable;
import net.minecraft.client.CloudStatus;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.GameType;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;

/**
 * Distant Horizons next to Aetherion (DH.1), only with {@code -PwithDh}: from 50 blocks above the
 * start spot, at a render distance of 6 chunks, the picture with DH's terrain and without it, on
 * Aetherion's terrain and on vanilla's; then with a shader pack without {@code dh_terrain}, where DH
 * must not draw, with one that has it (DH.3), and with the packs of {@code -PpacksDir}.
 */
final class DhSelfTest {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final String CALLER = "Aetherion self-test";
    private static final int RENDER_DISTANCE = 6;
    private static final int LOD_DISTANCE = 32;
    private static final int HEIGHT = 50;
    private static final int SETTLE = 100;
    private static final int BOX_SIZE = 20;
    private static final int BOX_SKY_LIGHT = 2;
    private static final int BOX_BLOCK_LIGHT = 1;
    /** The LODs are built in the background: done when {@link #STILL} pictures in a row, {@link #SETTLE} ticks apart, agree. */
    private static final int STILL = 6;
    private static final int BUILD_TIMEOUT = 3600;

    private enum Step { SETUP, BUILD, LODS_OFF, VANILLA_OFF, VANILLA_ON, PACK, DH_PACK, DH_SCALED, DH_SWITCHED_OFF, DH_SWITCHED_ON, REAL_LOAD, REAL_ON, REAL_SHADOW_OFF, REAL_SHADOW_ON, REAL_OFF, PACK_OFF, DONE }

    private final BiConsumer<String, Boolean> check;
    private Step step = Step.SETUP;
    private int ticks;
    private int total;
    private int still;
    private int savedDistance;
    private boolean savedTerrain;
    private CloudStatus savedClouds;
    private int drawnAt;
    private int stoppedAt;
    @Nullable
    private NativeImage last;
    private NativeImage on;
    private NativeImage off;
    private NativeImage vanillaOff;
    /** The real packs still to look at ({@code -PpacksDir}), and the current one's picture. */
    private final java.util.ArrayDeque<Path> realPacks = new java.util.ArrayDeque<>();
    private NativeImage realOn;
    private NativeImage realNoShadow;
    /** A box of the test's own in DH's world, {@link #BOX_SIZE} wide: beacon beams are drawn the same way. */
    @Nullable
    private IDhApiRenderableBoxGroup box;
    private Vec3 boxMin;
    private int shadowBuffersAt;
    private int buffersAt;
    private int glErrorsAt;
    private int fullWidth;
    private int savedRenderScale;

    DhSelfTest(BiConsumer<String, Boolean> check) {
        this.check = check;
    }

    boolean tick(Minecraft minecraft) {
        LocalPlayer player = minecraft.player;
        if (player == null) {
            check.accept("DH: still in the world", false);
            return true;
        }
        if (minecraft.screen != null) {
            minecraft.setScreen(null);
        }
        ticks++;
        IDhApiGraphicsConfig graphics = DhApi.Delayed.configs.graphics();
        switch (step) {
            case SETUP -> {
                check.accept("DH: connected, and its Iris accessor is Aetherion's", DhCompat.connected() && DhBridge.accessorBound());
                savedDistance = minecraft.options.renderDistance().get();
                savedTerrain = AetherionConfig.terrainRenderer;
                savedClouds = minecraft.options.cloudStatus().get();
                minecraft.options.pauseOnLostFocus = false;
                minecraft.options.hideGui = true;
                minecraft.options.renderDistance().set(RENDER_DISTANCE);
                minecraft.options.cloudStatus().set(CloudStatus.OFF);
                graphics.renderingEnabled().setValue(true, CALLER);
                graphics.chunkRenderDistance().setValue(LOD_DISTANCE, CALLER);
                graphics.genericRendering().cloudRenderingEnabled().setValue(false, CALLER);
                DhApi.Delayed.configs.worldGenerator().enableDistantWorldGeneration().setValue(true, CALLER);
                holdAbove(minecraft);
                terrain(minecraft, true);
                next(Step.BUILD);
            }
            case BUILD -> {
                total++;
                if (ticks < SETTLE) {
                    break;
                }
                NativeImage now = Screenshot.takeScreenshot(minecraft.getMainRenderTarget());
                double moved = last == null ? 1.0 : different(last, now);
                if (last != null) {
                    last.close();
                }
                last = now;
                ticks = 0;
                still = moved < 0.001 ? still + 1 : 0;
                boolean settled = still >= STILL;
                if (settled || total >= BUILD_TIMEOUT) {
                    check.accept(format("DH: its terrain settled after %d ticks (%.2f%% changed)", total, moved * 100), settled);
                    check.accept("DH: draws with Aetherion's terrain on (" + DhBridge.drawnPasses + " passes)", DhBridge.drawnPasses > 0);
                    on = save(minecraft, now, "lods");
                    last = null;
                    // No new terrain while the pictures are compared.
                    DhApi.Delayed.configs.worldGenerator().enableDistantWorldGeneration().setValue(false, CALLER);
                    graphics.renderingEnabled().setValue(false, CALLER);
                    next(Step.LODS_OFF);
                }
            }
            case LODS_OFF -> {
                if (ticks >= SETTLE) {
                    off = save(minecraft, Screenshot.takeScreenshot(minecraft.getMainRenderTarget()), "no_lods");
                    double share = different(on, off);
                    check.accept(format("DH: its terrain is in the picture (%.1f%% of it)", share * 100), share > 0.03);
                    terrain(minecraft, false);
                    next(Step.VANILLA_OFF);
                }
            }
            case VANILLA_OFF -> {
                if (ticks >= 2 * SETTLE) {
                    vanillaOff = save(minecraft, Screenshot.takeScreenshot(minecraft.getMainRenderTarget()), "vanilla_no_lods");
                    graphics.renderingEnabled().setValue(true, CALLER);
                    next(Step.VANILLA_ON);
                }
            }
            case VANILLA_ON -> {
                if (ticks >= 3 * SETTLE) {
                    NativeImage vanillaOn = save(minecraft, Screenshot.takeScreenshot(minecraft.getMainRenderTarget()), "vanilla_lods");
                    double without = different(off, vanillaOff);
                    double with = different(on, vanillaOn);
                    double share = different(vanillaOn, vanillaOff);
                    check.accept(format("DH: also in the picture on vanilla's terrain (%.1f%%)", share * 100), share > 0.03);
                    check.accept(format("DH: same picture on Aetherion's and vanilla's terrain (%.2f%% differ, %.2f%% without DH)",
                            with * 100, without * 100), with < without + 0.01);
                    vanillaOn.close();
                    vanillaOff.close();
                    terrain(minecraft, true);
                    try {
                        ShaderPackManager.select(PackSelfTest.installGbuffersTestPack(), message -> LOGGER.info("[Aetherion self-test] {}", message));
                    } catch (IOException e) {
                        check.accept("DH: test pack installed (" + e + ")", false);
                    }
                    next(Step.PACK);
                }
            }
            case PACK -> {
                if (ticks == 2 * SETTLE) {
                    check.accept("DH: shader pack on", ShaderPackManager.current() != null);
                    drawnAt = DhBridge.drawnPasses;
                    stoppedAt = DhBridge.stoppedPasses;
                } else if (ticks >= 3 * SETTLE) {
                    int drawn = DhBridge.drawnPasses - drawnAt;
                    int stopped = DhBridge.stoppedPasses - stoppedAt;
                    check.accept("DH: does not draw under a pack (" + drawn + " passes drawn, " + stopped + " stopped)", drawn == 0 && stopped > 0);
                    save(minecraft, Screenshot.takeScreenshot(minecraft.getMainRenderTarget()), "pack").close();
                    try {
                        ShaderPackManager.select(PackSelfTest.installDhTestPack(), message -> LOGGER.info("[Aetherion self-test] {}", message));
                    } catch (IOException e) {
                        check.accept("DH: its test pack installed (" + e + ")", false);
                    }
                    glErrorsAt = PackPipelines.glErrors;
                    addBox(player);
                    graphics.genericRendering().cloudRenderingEnabled().setValue(true, CALLER);
                    next(Step.DH_PACK);
                }
            }
            case DH_PACK -> {
                if (ticks == 2 * SETTLE) {
                    buffersAt = DhBridge.packBuffers;
                    shadowBuffersAt = DhBridge.packShadowBuffers;
                    DhBridge.packBoxes.clear();
                } else if (ticks >= 4 * SETTLE) {
                    check.accept("DH pack: clouds (dhClouds=on over clouds=off) and boxes draw " + DhBridge.packBoxes,
                            DhBridge.packBoxes.containsKey("Clouds") && DhBridge.packBoxes.containsKey("SelfTest"));
                    int[] sections = DhBridge.shadowSections();
                    check.accept(format("DH pack: dh_shadow draws (%d buffers; %d sections in the shadow map's box, %d outside)",
                            DhBridge.packShadowBuffers - shadowBuffersAt, sections[0], sections[1]),
                            PackPipelines.hasDhShadow() && DhBridge.packShadowBuffers > shadowBuffersAt && sections[0] > 0 && sections[1] > 0);
                    check.accept("DH pack: sees DISTANT_HORIZONS, dh_terrain draws (" + (DhBridge.packBuffers - buffersAt) + " buffers)",
                            seesDh() && PackPipelines.hasDhTerrain() && DhBridge.packBuffers > buffersAt);
                    save(minecraft, Screenshot.takeScreenshot(minecraft.getMainRenderTarget()), "dh_pack").close();
                    readBack("DH pack", true);
                    readBackBox(player);
                    fullWidth = PackPipelines.targetWidth();
                    savedRenderScale = AetherionConfig.shaderRenderScale;
                    AetherionConfig.setShaderRenderScale(50);
                    next(Step.DH_SCALED);
                }
            }
            case DH_SCALED -> {
                // Every target changes its size, as when the window is resized.
                if (ticks >= SETTLE) {
                    int width = PackPipelines.targetWidth();
                    check.accept(format("DH pack at half render scale: targets %d wide instead of %d", width, fullWidth), width == fullWidth / 2);
                    readBack("DH pack at half render scale", true);
                    AetherionConfig.setShaderRenderScale(savedRenderScale);
                    graphics.renderingEnabled().setValue(false, CALLER);
                    next(Step.DH_SWITCHED_OFF);
                }
            }
            case DH_SWITCHED_OFF -> {
                if (ticks >= 2 * SETTLE) {
                    check.accept("DH pack: DH switched off, the pack was loaded again without DISTANT_HORIZONS",
                            ShaderPackManager.current() != null && !seesDh() && !PackPipelines.hasDhTerrain());
                    readBack("DH pack", false);
                    graphics.renderingEnabled().setValue(true, CALLER);
                    next(Step.DH_SWITCHED_ON);
                }
            }
            case DH_SWITCHED_ON -> {
                if (ticks == 2 * SETTLE) {
                    buffersAt = DhBridge.packBuffers;
                } else if (ticks >= 4 * SETTLE) {
                    check.accept("DH pack: DH switched on again, drawn by the pack again",
                            seesDh() && DhBridge.packBuffers > buffersAt);
                    int errors = PackPipelines.glErrors - glErrorsAt;
                    check.accept("DH pack: no OpenGL errors (" + errors + ")", errors == 0);
                    findRealPacks();
                    next(Step.REAL_LOAD);
                }
            }
            case REAL_LOAD -> {
                if (realPacks.isEmpty()) {
                    ShaderPackManager.disable();
                    if (box != null) {
                        DhBridge.level().getRenderRegister().remove(box.getId());
                    }
                    graphics.genericRendering().cloudRenderingEnabled().setValue(false, CALLER);
                    drawnAt = DhBridge.drawnPasses;
                    next(Step.PACK_OFF);
                } else {
                    glErrorsAt = PackPipelines.glErrors;
                    ShaderPackManager.select(realPacks.peek().getFileName().toString(), message -> LOGGER.info("[Aetherion self-test] {}", message));
                    next(Step.REAL_ON);
                }
            }
            case REAL_ON -> {
                if (!isLoaded(realPacks.peek(), true) && ticks < BUILD_TIMEOUT / 2) {
                    total = ticks; // the wait starts when the pack is there
                } else if (ticks == total + SETTLE) {
                    DhBridge.packBoxes.clear(); // only now: the pack before drew until this one was loaded
                } else if (ticks >= total + 3 * SETTLE) {
                    if (PackPipelines.hasDhTerrain()) {
                        check.accept("DH with " + shortName() + ": boxes drawn, clouds not, as the pack says " + DhBridge.packBoxes,
                                DhBridge.packBoxes.containsKey("SelfTest") && !DhBridge.packBoxes.containsKey("Clouds"));
                    }
                    realOn = save(minecraft, Screenshot.takeScreenshot(minecraft.getMainRenderTarget()), shortName() + "_lods");
                    buffersAt = PackPipelines.hasDhTerrain() ? 1 : 0;
                    if (ShaderPackManager.current().options().all().containsKey("DISTANT_HORIZONS_SHADOWMAP")) {
                        dayTime(minecraft, 10500L); // long shadows
                        options("384.0", "false");
                        next(Step.REAL_SHADOW_OFF);
                    } else {
                        graphics.renderingEnabled().setValue(false, CALLER);
                        next(Step.REAL_OFF);
                    }
                }
            }
            case REAL_SHADOW_OFF -> {
                if (ticks >= 5 * SETTLE) {
                    check.accept("DH with " + shortName() + ": no distant shadows without its option", !PackPipelines.hasDhShadow());
                    realNoShadow = save(minecraft, Screenshot.takeScreenshot(minecraft.getMainRenderTarget()), shortName() + "_evening");
                    options("384.0", "true");
                    next(Step.REAL_SHADOW_ON);
                }
            }
            case REAL_SHADOW_ON -> {
                if (ticks == 3 * SETTLE) {
                    shadowBuffersAt = DhBridge.packShadowBuffers;
                } else if (ticks >= 5 * SETTLE) {
                    int buffers = DhBridge.packShadowBuffers - shadowBuffersAt;
                    NativeImage shadows = save(minecraft, Screenshot.takeScreenshot(minecraft.getMainRenderTarget()), shortName() + "_evening_shadows");
                    double[] change = darkerAndBrighter(realNoShadow, shadows);
                    check.accept(format("DH with %s: distant shadows with its option (%d buffers, %.2f%% of the distant terrain darker, %.2f%% brighter)",
                            shortName(), buffers, change[0] * 100, change[1] * 100),
                            PackPipelines.hasDhShadow() && buffers > 0 && change[0] > 0.005 && change[0] > 5 * change[1]);
                    shadows.close();
                    realNoShadow.close();
                    dayTime(minecraft, 6000L);
                    options("128.0", "false");
                    graphics.renderingEnabled().setValue(false, CALLER);
                    next(Step.REAL_OFF);
                }
            }
            case REAL_OFF -> {
                if (!isLoaded(realPacks.peek(), false) && ticks < BUILD_TIMEOUT / 2) {
                    total = ticks;
                } else if (ticks >= total + 3 * SETTLE) {
                    NativeImage without = save(minecraft, Screenshot.takeScreenshot(minecraft.getMainRenderTarget()), shortName() + "_no_lods");
                    double share = different(realOn, without);
                    boolean hasDh = buffersAt == 1;
                    int errors = PackPipelines.glErrors - glErrorsAt;
                    check.accept(format("DH with %s: %s, %.1f%% of the picture differs without DH, %d OpenGL errors", shortName(),
                            hasDh ? "distant terrain drawn" : "no dh_terrain", share * 100, errors),
                            errors == 0 && PackPipelines.isActive() && (!hasDh || share > 0.03));
                    without.close();
                    realOn.close();
                    realPacks.poll();
                    graphics.renderingEnabled().setValue(true, CALLER);
                    next(Step.REAL_LOAD);
                }
            }
            case PACK_OFF -> {
                // DH rebuilds its buffers when a pack goes on or off: wait for the same picture as before.
                if (ticks % SETTLE == 0) {
                    NativeImage now = Screenshot.takeScreenshot(minecraft.getMainRenderTarget());
                    double changed = different(on, now);
                    if (changed < 0.01 || ticks >= BUILD_TIMEOUT / 2) {
                        check.accept(format("DH: same picture again after the pack (%.2f%% differ, %d ticks)", changed * 100, ticks),
                                changed < 0.01 && DhBridge.drawnPasses > drawnAt);
                        save(minecraft, now, "after_pack").close();
                        on.close();
                        off.close();
                        restore(minecraft);
                        next(Step.DONE);
                    } else {
                        now.close();
                    }
                }
            }
            case DONE -> {
                return true;
            }
        }
        return false;
    }

    /** Straight ahead, beyond the world's terrain, a little above the horizon. */
    private void addBox(LocalPlayer player) {
        Vec3 centre = player.getEyePosition().add(Vec3.directionFromRotation(0.0F, player.getYRot()).scale(150.0)).add(0.0, 25.0, 0.0);
        boxMin = centre.subtract(BOX_SIZE / 2.0, BOX_SIZE / 2.0, BOX_SIZE / 2.0);
        if (DhBridge.level() == null) {
            check.accept("DH: its world is known", false);
            return;
        }
        box = DhApi.Delayed.customRenderObjectFactory.createForSingleBox("Aetherion:SelfTest", new DhApiRenderableBox(
                new DhApiVec3d(boxMin.x, boxMin.y, boxMin.z), new DhApiVec3d(boxMin.x + BOX_SIZE, boxMin.y + BOX_SIZE, boxMin.z + BOX_SIZE),
                new java.awt.Color(255, 40, 40), EDhApiBlockMaterial.ILLUMINATED));
        box.setSkyLight(BOX_SKY_LIGHT);
        box.setBlockLight(BOX_BLOCK_LIGHT);
        DhBridge.level().getRenderRegister().add(box);
    }

    /** Targets 5 and 6 as for terrain, 11 = material, light map, red: every pixel of the box lies on the face its normal names. */
    private void readBackBox(LocalPlayer player) {
        PackPipelines.TargetImage position = PackPipelines.readTarget(5);
        PackPipelines.TargetImage data = PackPipelines.readTarget(6);
        PackPipelines.TargetImage boxes = PackPipelines.readTarget(11);
        if (position == null || data == null || boxes == null) {
            check.accept("DH pack: the box's targets can be read", false);
            return;
        }
        Vec3 eye = player.getEyePosition();
        double[] centre = {boxMin.x + BOX_SIZE / 2.0 - eye.x, boxMin.y + BOX_SIZE / 2.0 - eye.y, boxMin.z + BOX_SIZE / 2.0 - eye.z};
        int drawn = 0;
        int onFace = 0;
        int lit = 0;
        int clouds = 0;
        for (int i = 0; i < boxes.data().length; i += 4) {
            if (boxes.data()[i + 3] < 0.5F) {
                continue;
            }
            if (Math.round(boxes.data()[i]) != EDhApiBlockMaterial.ILLUMINATED.index) {
                clouds++;
                continue;
            }
            drawn++;
            int normal = Math.round(data.data()[i + 1]);
            int axis = Math.abs(normal) - 1;
            boolean inside = axis >= 0 && axis < 3;
            for (int a = 0; a < 3 && inside; a++) {
                double from = position.data()[i + a] - centre[a];
                inside = a == axis ? Math.abs(from * Integer.signum(normal) - BOX_SIZE / 2.0) < 0.1 : Math.abs(from) < BOX_SIZE / 2.0 + 0.1;
            }
            onFace += inside ? 1 : 0;
            boolean light = Math.abs(data.data()[i + 2] - (BOX_BLOCK_LIGHT + 0.5F) / 16.0F) < 0.01F
                    && Math.abs(data.data()[i + 3] - (BOX_SKY_LIGHT + 0.5F) / 16.0F) < 0.01F;
            lit += light && boxes.data()[i + 1] < 0.7F && boxes.data()[i + 2] > 0.95F ? 1 : 0;
        }
        check.accept(format("DH pack: a box is drawn at its place, normals right (%.2f%% of %d pixels)", 100.0 * onFace / Math.max(1, drawn), drawn),
                drawn > 500 && onFace > drawn * 0.99);
        check.accept(format("DH pack: the box's light, colour and the real light map (%.2f%%)", 100.0 * lit / Math.max(1, drawn)),
                drawn > 0 && lit == drawn);
        check.accept("DH pack: clouds in the picture (" + clouds + " pixels)", clouds > 500);
    }

    private static boolean seesDh() {
        return ShaderPackManager.current() != null && ShaderPackManager.current().environment().distantHorizons();
    }

    private static boolean isLoaded(Path pack, boolean withDh) {
        return ShaderPackManager.current() != null && ShaderPackManager.current().name().equals(pack.getFileName().toString())
                && seesDh() == withDh && PackPipelines.isActive();
    }

    private String shortName() {
        return realPacks.peek().getFileName().toString().replaceAll("\u00A7.", "").replaceAll("[^A-Za-z].*", "").toLowerCase(Locale.ROOT);
    }

    private void findRealPacks() {
        String dir = System.getProperty("aetherion.compileTestPacks", "");
        if (dir.isBlank()) {
            return;
        }
        try (var entries = Files.list(Path.of(dir))) {
            for (Path pack : entries.filter(p -> p.getFileName().toString().endsWith(".zip")).sorted().toList()) {
                Path copy = ShaderPackManager.directory().resolve(pack.getFileName().toString());
                if (!Files.exists(copy)) {
                    Files.createDirectories(copy.getParent());
                    Files.copy(pack, copy);
                }
                realPacks.add(copy);
            }
        } catch (IOException e) {
            check.accept("DH: real packs found (" + e + ")", false);
        }
    }

    /**
     * The test pack's targets: 5 = position relative to the camera, 6 = material, normal (x + 2y + 3z),
     * block and sky light, 7 = what composite makes of both depths.
     */
    private void readBack(String name, boolean expected) {
        PackPipelines.TargetImage position = PackPipelines.readTarget(5);
        PackPipelines.TargetImage data = PackPipelines.readTarget(6);
        PackPipelines.TargetImage depths = PackPipelines.readTarget(7);
        if (!expected) {
            PackPipelines.TargetImage distant = PackPipelines.readTarget(9);
            boolean empty = distant != null && !distant.any((r, g, b, a) -> r < 1.0F || g < 1.0F);
            check.accept(name + ": without DH dhDepthTex and dhDepthTex1 are 1 everywhere", empty);
            return;
        }
        if (position == null || data == null || depths == null) {
            check.accept(name + ": its targets can be read", false);
            return;
        }
        int pixels = position.width() * position.height();
        int drawn = 0;
        int depthAgrees = 0;
        int positionAgrees = 0;
        int goodNormal = 0;
        int up = 0;
        int upInSun = 0;
        int goodMaterial = 0;
        java.util.TreeMap<Integer, Integer> materials = new java.util.TreeMap<>();
        java.util.List<Float> heights = new java.util.ArrayList<>();
        for (int i = 0; i < pixels * 4; i += 4) {
            boolean here = position.data()[i + 3] > 0.5F;
            depthAgrees += here == depths.data()[i + 2] < 1.0F ? 1 : 0;
            if (!here) {
                continue;
            }
            drawn++;
            positionAgrees += depths.data()[i] < 0.01F ? 1 : 0;
            int material = Math.round(data.data()[i]);
            materials.merge(material, 1, Integer::sum);
            goodMaterial += material > 0 && material < 16 ? 1 : 0;
            float normal = Math.abs(data.data()[i + 1]);
            goodNormal += normal == 1.0F || normal == 2.0F || normal == 3.0F ? 1 : 0;
            if (data.data()[i + 1] == 2.0F) {
                up++;
                upInSun += data.data()[i + 3] > 0.9F && data.data()[i + 3] < 1.0F ? 1 : 0;
            }
            if (depths.data()[i + 3] < 1.0F) {
                heights.add(Math.abs(depths.data()[i + 1]));
            }
        }
        heights.sort(null);
        float median = heights.isEmpty() ? Float.NaN : heights.get(heights.size() / 2);
        check.accept(name + format(": distant terrain in the targets (%.1f%% of the pixels)", 100.0 * drawn / pixels), drawn > pixels * 0.03);
        check.accept(name + format(": dhDepthTex1 marks the same pixels (%.3f%%)", 100.0 * depthAgrees / pixels), depthAgrees > pixels * 0.999);
        check.accept(name + format(": position from dhDepthTex1 and dhProjectionInverse is the drawn one (%.2f%% within 1%%)",
                100.0 * positionAgrees / Math.max(1, drawn)), drawn > 0 && positionAgrees > drawn * 0.99);
        check.accept(name + format(": normals along one axis (%.2f%%)", 100.0 * goodNormal / Math.max(1, drawn)), drawn > 0 && goodNormal == drawn);
        check.accept(name + format(": materials known (%.2f%%; id=pixels %s)", 100.0 * goodMaterial / Math.max(1, drawn), materials),
                drawn > 0 && goodMaterial > drawn * 0.9 && materials.size() > 1);
        check.accept(name + format(": sky light on top faces (%.1f%% of %d pixels full)", 100.0 * upInSun / Math.max(1, up), up),
                up > 0 && upInSun > up * 0.6);
        check.accept(name + format(": lines up with the world where both are drawn (median height difference %.2f blocks, %d pixels)",
                median, heights.size()), heights.size() > 100 && median < 1.5F);
        readBackWater(name);
        readBackShadow(name);
    }

    /** Target 10, see the test pack's composite: distant terrain beyond the world's, looked up in the shadow map. */
    private void readBackShadow(String name) {
        PackPipelines.TargetImage image = PackPipelines.readTarget(10);
        PackPipelines.TargetImage distant = PackPipelines.readTarget(9);
        PackPipelines.TargetImage water = PackPipelines.readTarget(8);
        if (image == null || distant == null || water == null) {
            check.accept(name + ": its shadow target can be read", false);
            return;
        }
        int seen = 0;
        int fromDh = 0;
        int lit = 0;
        int above = 0;
        int underWater = 0;
        int waterCasts = 0;
        for (int i = 0; i < image.width() * image.height() * 4; i += 4) {
            if (image.data()[i + 3] < 0.5F) {
                continue;
            }
            seen++;
            float below = image.data()[i];
            float belowSolid = image.data()[i + 1];
            fromDh += image.data()[i + 2] > 0.5F ? 1 : 0;
            lit += Math.abs(belowSolid) < 1.5F ? 1 : 0;
            above += below < -1.5F ? 1 : 0;
            if (water.data()[i + 3] > 0.5F) {
                underWater++;
                waterCasts += Math.round(image.data()[i + 2]) == 12 && below > belowSolid ? 1 : 0;
            }
        }
        check.accept(format("%s: shadow planes of -1 reach DH's distance (%.1f blocks)", name, distant.data()[2]),
                Math.abs(distant.data()[2] - LOD_DISTANCE * 16) < 0.5F);
        check.accept(format("%s: distant terrain is in the shadow map (%.1f%% of %d pixels)", name, 100.0 * fromDh / Math.max(1, seen), seen),
                seen > 500 && fromDh > seen * 0.98);
        check.accept(format("%s: at its own place there (%.1f%% are the map's surface, %.1f%% above it)", name,
                100.0 * lit / Math.max(1, seen), 100.0 * above / Math.max(1, seen)), seen > 0 && lit > seen * 0.5 && above < seen * 0.05);
        check.accept(format("%s: distant water casts in shadowtex0 only (%.1f%% of %d pixels under water)", name,
                100.0 * waterCasts / Math.max(1, underWater), underWater), underWater > 100 && waterCasts > underWater * 0.8);
    }

    private void options(String shadowDistance, String distantShadows) {
        try {
            ShaderPackManager.setOptions(java.util.Map.of("shadowDistance", shadowDistance, "DISTANT_HORIZONS_SHADOWMAP", distantShadows),
                    message -> LOGGER.info("[Aetherion self-test] {}", message));
        } catch (IOException e) {
            check.accept("DH: pack options set (" + e + ")", false);
        }
    }

    private static void dayTime(Minecraft minecraft, long time) {
        MinecraftServer server = minecraft.getSingleplayerServer();
        server.submit(() -> server.overworld().setDayTime(time)).join();
    }

    /** Targets 8 = what {@code dh_water} got (material, height, room to what is behind), 9 = dhDepthTex and dhDepthTex1. */
    private void readBackWater(String name) {
        PackPipelines.TargetImage water = PackPipelines.readTarget(8);
        PackPipelines.TargetImage distant = PackPipelines.readTarget(9);
        if (water == null || distant == null) {
            check.accept(name + ": its water targets can be read", false);
            return;
        }
        int pixels = water.width() * water.height();
        int drawn = 0;
        int isWater = 0;
        int atSeaLevel = 0;
        int inFront = 0;
        int depthRight = 0;
        for (int i = 0; i < pixels * 4; i += 4) {
            float all = distant.data()[i];
            float solid = distant.data()[i + 1];
            boolean here = water.data()[i + 3] > 0.5F;
            depthRight += here ? all < solid ? 1 : 0 : all <= solid ? 1 : 0;
            if (!here) {
                continue;
            }
            drawn++;
            isWater += Math.round(water.data()[i]) == 12 ? 1 : 0;
            float height = water.data()[i + 1];
            atSeaLevel += height > 62.0F && height < 63.1F ? 1 : 0;
            inFront += water.data()[i + 2] > 0.0F ? 1 : 0;
        }
        check.accept(format("%s: distant water in the targets (%.1f%% of the pixels, %.1f%% of them water)", name,
                100.0 * drawn / pixels, 100.0 * isWater / Math.max(1, drawn)), drawn > pixels * 0.005 && isWater > drawn * 0.9);
        check.accept(format("%s: the water lies at sea level (%.1f%%)", name, 100.0 * atSeaLevel / Math.max(1, drawn)),
                drawn > 0 && atSeaLevel > drawn * 0.9);
        check.accept(format("%s: while it is drawn both depth textures hold what lies behind it (%.2f%%)", name,
                100.0 * inFront / Math.max(1, drawn)), drawn > 0 && inFront > drawn * 0.999);
        check.accept(format("%s: dhDepthTex has the water, dhDepthTex1 has not (%.3f%%)", name, 100.0 * depthRight / pixels),
                depthRight > pixels * 0.999);
    }

    private void next(Step to) {
        step = to;
        ticks = 0;
    }

    private void restore(Minecraft minecraft) {
        minecraft.options.hideGui = false;
        minecraft.options.cloudStatus().set(savedClouds);
        minecraft.options.renderDistance().set(savedDistance);
        terrain(minecraft, savedTerrain);
    }

    private static void terrain(Minecraft minecraft, boolean aetherion) {
        AetherionConfig.setTerrainRenderer(aetherion);
        minecraft.levelRenderer.allChanged();
    }

    /** Spectator, so nothing falls, no hand is drawn and terrain never blocks the spot; noon, stopped. */
    private static void holdAbove(Minecraft minecraft) {
        MinecraftServer server = minecraft.getSingleplayerServer();
        java.util.UUID id = minecraft.player.getUUID();
        server.submit(() -> {
            server.getGameRules().getRule(GameRules.RULE_DAYLIGHT).set(false, server);
            server.overworld().setDayTime(6000L);
            ServerPlayer player = server.getPlayerList().getPlayer(id);
            player.setGameMode(GameType.SPECTATOR);
            player.teleportTo(player.serverLevel(), player.getX(), player.getY() + HEIGHT, player.getZ(), player.getYRot(), 10.0F);
        }).join();
    }

    private static NativeImage save(Minecraft minecraft, NativeImage image, String name) {
        Path out = minecraft.gameDirectory.toPath().resolve("screenshots").resolve("aetherion_dh_" + name + ".png");
        try {
            Files.createDirectories(out.getParent());
            image.writeToFile(out);
        } catch (IOException e) {
            LOGGER.warn("[Aetherion self-test] {}", out, e);
        }
        return image;
    }

    /** In the band of the picture with the distant terrain: shares of pixels at least 10 of 255 darker and brighter in {@code b}. */
    private static double[] darkerAndBrighter(NativeImage a, NativeImage b) {
        if (a.getWidth() != b.getWidth() || a.getHeight() != b.getHeight()) {
            return new double[2]; // resized during the run
        }
        int darker = 0;
        int brighter = 0;
        int count = 0;
        for (int y = a.getHeight() * 48 / 100; y < a.getHeight() * 66 / 100; y++) {
            for (int x = 0; x < a.getWidth(); x++) {
                int p = a.getPixelRGBA(x, y);
                int q = b.getPixelRGBA(x, y);
                int change = (q & 255) + (q >> 8 & 255) + (q >> 16 & 255) - (p & 255) - (p >> 8 & 255) - (p >> 16 & 255);
                darker += change < -30 ? 1 : 0;
                brighter += change > 30 ? 1 : 0;
                count++;
            }
        }
        return new double[]{(double) darker / count, (double) brighter / count};
    }

    /** Share of pixels where a channel differs by more than 24 of 255 (DH dithers its edges). */
    private static double different(NativeImage a, NativeImage b) {
        if (a.getWidth() != b.getWidth() || a.getHeight() != b.getHeight()) {
            LOGGER.warn("[Aetherion self-test] the window was resized during the run ({}x{}, then {}x{}): pictures cannot be compared",
                    a.getWidth(), a.getHeight(), b.getWidth(), b.getHeight());
            return 1.0;
        }
        int count = 0;
        for (int y = 0; y < a.getHeight(); y++) {
            for (int x = 0; x < a.getWidth(); x++) {
                int p = a.getPixelRGBA(x, y);
                int q = b.getPixelRGBA(x, y);
                if (Math.abs((p & 255) - (q & 255)) > 24 || Math.abs((p >> 8 & 255) - (q >> 8 & 255)) > 24
                        || Math.abs((p >> 16 & 255) - (q >> 16 & 255)) > 24) {
                    count++;
                }
            }
        }
        return (double) count / (a.getWidth() * a.getHeight());
    }

    private static String format(String text, Object... args) {
        return String.format(Locale.ROOT, text, args);
    }
}
