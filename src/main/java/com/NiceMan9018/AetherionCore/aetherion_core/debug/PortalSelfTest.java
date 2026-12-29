package com.NiceMan9018.AetherionCore.aetherion_core.debug;

import com.NiceMan9018.AetherionCore.aetherion_core.chunk.TerrainRenderer;
import com.NiceMan9018.AetherionCore.aetherion_core.portal.PortalRenderer;
import com.NiceMan9018.AetherionCore.aetherion_core.portal.SecondaryWorldRenderer;
import com.NiceMan9018.AetherionCore.aetherion_core.world.RenderWorldContext;
import com.NiceMan9018.AetherionCore.aetherion_core.world.WorldContextManager;
import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.logging.LogUtils;
import java.util.Locale;
import java.util.function.BiConsumer;
import javax.annotation.Nullable;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.client.event.RenderFrameEvent;
import net.neoforged.neoforge.common.NeoForge;
import org.slf4j.Logger;

/**
 * Phase 4a part of the self-test: opens a portal straight ahead of a pinned camera, waits until the
 * secondary world is meshed, checks the counters, then compares a frame with the portal open against
 * one with it closed. Pixels inside the portal must change; pixels well outside it must not (the
 * stencil keeps B inside the portal). Also measures FPS with and without the portal.
 */
final class PortalSelfTest {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final int RADIUS = 4;
    private static final int TIMEOUT_TICKS = 1200;
    private static final long MEASURE_NANOS = 6_000_000_000L;

    private enum Step { OPEN, WAIT, VERIFY, CLOSE, MEASURE_CLOSED, REOPEN, SCALE, MEASURE_OPEN, MEASURE_SCALED, DONE }

    private final BiConsumer<String, Boolean> check;
    private final ResourceKey<Level> target;
    private Step step = Step.OPEN;
    private int ticks;
    private int idleTicks;
    private long measureStart;
    private double fpsOpen;
    private double fpsClosed;
    private boolean idleTimedOut;
    @Nullable
    private NativeImage open;
    private boolean savedHideGui;
    private boolean savedPause;
    /** 8.3: Portal Render Scale before the test (-1 = not changed), and the full-size frame. */
    private int savedPortalScale = -1;
    @Nullable
    private NativeImage scaleFull;
    private int scaledAt;
    private double fpsScaled;

    private Vec3 pinnedPos;
    private float pinnedYaw;
    private static volatile long frames;
    private static volatile boolean counting;

    PortalSelfTest(BiConsumer<String, Boolean> check, ResourceKey<Level> target) {
        this.check = check;
        this.target = target;
        NeoForge.EVENT_BUS.addListener(PortalSelfTest::onFrame);
    }

    private static void onFrame(RenderFrameEvent.Post event) {
        if (counting) {
            frames++;
        }
    }

    boolean tick(Minecraft minecraft) {
        if (minecraft.player == null || minecraft.level == null) {
            check.accept("world still loaded during portal test", false);
            return true;
        }
        if (minecraft.screen != null) {
            minecraft.setScreen(null);
        }
        pin(minecraft);
        ticks++;
        switch (step) {
            case OPEN -> {
                savedHideGui = minecraft.options.hideGui;
                savedPause = minecraft.options.pauseOnLostFocus;
                minecraft.options.hideGui = true;
                minecraft.options.pauseOnLostFocus = false;
                pinnedPos = minecraft.player.position();
                pinnedYaw = minecraft.player.getYRot();
                pin(minecraft);
                placeGlassInTarget(minecraft);
                DebugViewports.open(target, RADIUS);
                LOGGER.info("[Aetherion self-test] portal into {} opened", target.location());
                next(Step.WAIT);
            }
            case WAIT -> {
                RenderWorldContext context = context();
                SecondaryWorldRenderer world = context == null ? null : context.portalRenderer();
                TerrainRenderer terrain = world == null ? null : world.terrain();
                int expected = (2 * RADIUS + 1) * (2 * RADIUS + 1);
                // B keeps ticking, so sections are re-dirtied all the time: wait for every visible one to be built once.
                boolean idle = terrain != null && terrain.stats.visible > 0 && terrain.unbuiltVisible() == 0
                        && context.level().getChunkSource().getLoadedChunksCount() >= expected;
                // Not "ingest queue empty": the feed sends world state every 20 ticks, so it is briefly non-empty.
                idleTicks = idle ? idleTicks + 1 : 0;
                if (ticks % 200 == 0) {
                    LOGGER.info("[Aetherion self-test] portal wait {}: {}; chunks {}/{}; ingest pending {}", ticks,
                            terrain == null ? "no terrain" : terrain.idleDiagnostics(),
                            context == null ? 0 : context.level().getChunkSource().getLoadedChunksCount(), expected,
                            context == null ? -1 : context.ingest().pendingCount());
                }
                if (ticks >= 60 && idleTicks >= 20) {
                    check.accept("portal world meshed (" + ticks + " ticks; " + terrain.idleDiagnostics() + ")", true);
                    next(Step.VERIFY);
                } else if (ticks > TIMEOUT_TICKS) {
                    check.accept("portal world meshed within " + TIMEOUT_TICKS + " ticks", false);
                    idleTimedOut = true;
                    LOGGER.info("[Aetherion self-test] portal idle diagnostics: {}; chunks {}/{}; ingest pending {}",
                            terrain == null ? "no terrain" : terrain.idleDiagnostics(),
                            context == null ? 0 : context.level().getChunkSource().getLoadedChunksCount(), expected,
                            context == null ? -1 : context.ingest().pendingCount());
                    next(Step.VERIFY);
                }
            }
            case VERIFY -> {
                if (ticks < 5) {
                    return false; // a few frames with the final meshes
                }
                verify(minecraft);
                open = Screenshot.takeScreenshot(minecraft.getMainRenderTarget());
                Screenshot.grab(minecraft.gameDirectory, "aetherion_portal.png", minecraft.getMainRenderTarget(), message -> {
                });
                next(Step.CLOSE);
            }
            case CLOSE -> {
                // Closed frame right after the open one, so daylight and clouds have not moved.
                if (ticks == 1) {
                    DebugViewports.close();
                    check.accept("dormant after closing the portal", WorldContextManager.get().isDormant());
                } else if (ticks == 3) {
                    NativeImage closed = Screenshot.takeScreenshot(minecraft.getMainRenderTarget());
                    compare(open, closed);
                    closed.close();
                    open.close();
                    open = null;
                    next(Step.MEASURE_CLOSED);
                }
            }
            case MEASURE_CLOSED -> {
                if (measure()) {
                    fpsClosed = fps();
                    next(Step.REOPEN);
                }
            }
            case REOPEN -> {
                if (ticks == 1) {
                    DebugViewports.open(target, RADIUS);
                } else if (ticks >= 200) { // let B mesh again before measuring
                    next(Step.SCALE);
                }
            }
            case SCALE -> {
                if (scaleStep(minecraft)) {
                    next(Step.MEASURE_OPEN);
                }
            }
            case MEASURE_OPEN -> {
                if (measure()) {
                    fpsOpen = fps();
                    savedPortalScale = com.NiceMan9018.AetherionCore.aetherion_core.AetherionConfig.portalRenderScale;
                    com.NiceMan9018.AetherionCore.aetherion_core.AetherionConfig.setPortalRenderScale(50);
                    next(Step.MEASURE_SCALED);
                }
            }
            case MEASURE_SCALED -> {
                // 8.3: the same portal at 0.50x, same session; 20 ticks to settle, then as measure().
                if (ticks == 20) {
                    frames = 0;
                    measureStart = System.nanoTime();
                    counting = true;
                } else if (ticks > 20 && System.nanoTime() - measureStart >= MEASURE_NANOS) {
                    counting = false;
                    fpsScaled = fps();
                    LOGGER.info("[Aetherion self-test] portal FPS: {} open, {} open at 0.50x portal scale, {} closed (radius {} chunks in B)",
                            String.format(Locale.ROOT, "%.1f", fpsOpen), String.format(Locale.ROOT, "%.1f", fpsScaled),
                            String.format(Locale.ROOT, "%.1f", fpsClosed), RADIUS);
                    restore(minecraft);
                    next(Step.DONE);
                    return true;
                }
            }
            case DONE -> {
                return true;
            }
        }
        return false;
    }

    /**
     * 8.3: Portal Render Scale. At 0.50x the portal's world is drawn into a target half the window's
     * size, scissored to the portal's rectangle, and stretched into its pixels: the picture is the same
     * scene, the portal softer, the rest of the screen unchanged, no GL errors. Back at the saved scale the
     * target is freed. Returns true when done.
     */
    private boolean scaleStep(Minecraft minecraft) {
        var main = minecraft.getMainRenderTarget();
        if (ticks == 2) {
            scaleFull = Screenshot.takeScreenshot(main);
            savedPortalScale = com.NiceMan9018.AetherionCore.aetherion_core.AetherionConfig.portalRenderScale;
            scaledAt = com.NiceMan9018.AetherionCore.aetherion_core.portal.PortalScale.portalsScaled;
            com.NiceMan9018.AetherionCore.aetherion_core.AetherionConfig.setPortalRenderScale(50);
        } else if (ticks == 6) {
            NativeImage half = Screenshot.takeScreenshot(main);
            int[] size = com.NiceMan9018.AetherionCore.aetherion_core.portal.PortalScale.size();
            int[] scissor = com.NiceMan9018.AetherionCore.aetherion_core.portal.PortalScale.lastScissor.clone();
            int scaled = com.NiceMan9018.AetherionCore.aetherion_core.portal.PortalScale.portalsScaled - scaledAt;
            int expected = Math.round(main.width * 0.5F);
            check.accept(String.format(Locale.ROOT, "portal scale: at 0.50x the portal's world draws %d px wide (expected %d, window"
                            + " %d), scissored to the portal (%d x %d of the target), %d portal frames scaled", size == null ? 0 : size[0],
                            expected, main.width, scissor[2], scissor[3], scaled),
                    size != null && size[0] == expected && scaled >= 3 && scissor[2] > 0 && scissor[2] < size[0]
                            && scissor[3] > 0 && scissor[3] <= size[1]);
            int w = half.getWidth();
            int h = half.getHeight();
            // The portal (2 x 3 blocks, 2 blocks ahead) covers the middle; the edges show the player's world.
            int[] inside = {w * 2 / 5, h * 2 / 5, w * 3 / 5, h * 3 / 5};
            int[] outside = {0, 0, w / 8, h};
            double diffIn = meanDifference(scaleFull, half, inside);
            double diffOut = meanDifference(scaleFull, half, outside);
            double edgesFull = edgeEnergy(scaleFull, inside);
            double edgesHalf = edgeEnergy(half, inside);
            check.accept(String.format(Locale.ROOT, "portal scale: the portal shows the same scene, softer (mean difference %.1f,"
                            + " neighbour contrast %.2f -> %.2f), the player's world unchanged (%.1f), no GL errors (%d)", diffIn,
                            edgesFull, edgesHalf, diffOut, PortalRenderer.glErrors),
                    diffIn < 25.0 && edgesHalf < edgesFull && diffOut < 3.0 && PortalRenderer.glErrors == 0);
            Screenshot.grab(minecraft.gameDirectory, "aetherion_portal_scale50.png", main, message -> {
            });
            half.close();
            scaleFull.close();
            scaleFull = null;
            com.NiceMan9018.AetherionCore.aetherion_core.AetherionConfig.setPortalRenderScale(savedPortalScale);
        } else if (ticks == 10) {
            check.accept("portal scale: back at " + savedPortalScale + " % the offscreen target is freed",
                    savedPortalScale < 100 || com.NiceMan9018.AetherionCore.aetherion_core.portal.PortalScale.size() == null);
            savedPortalScale = -1;
            return true;
        }
        return false;
    }

    /** Mean absolute RGB difference in a box (x0, y0, x1, y1), 0..255. */
    private static double meanDifference(NativeImage a, NativeImage b, int[] box) {
        long sum = 0;
        long count = 0;
        for (int y = box[1]; y < box[3]; y += 2) {
            for (int x = box[0]; x < box[2]; x += 2) {
                int p = a.getPixelRGBA(x, y);
                int q = b.getPixelRGBA(x, y);
                for (int shift = 0; shift < 24; shift += 8) {
                    sum += Math.abs((p >> shift & 0xFF) - (q >> shift & 0xFF));
                }
                count += 3;
            }
        }
        return count == 0 ? 0.0 : (double) sum / count;
    }

    /** Mean luminance difference between horizontal neighbours in a box: lower for a softer picture. */
    private static double edgeEnergy(NativeImage image, int[] box) {
        double sum = 0;
        long count = 0;
        for (int y = box[1]; y < box[3]; y += 2) {
            int last = luminance(image.getPixelRGBA(box[0], y));
            for (int x = box[0] + 1; x < box[2]; x++) {
                int l = luminance(image.getPixelRGBA(x, y));
                sum += Math.abs(l - last);
                last = l;
                count++;
            }
        }
        return count == 0 ? 0.0 : sum / count;
    }

    private static int luminance(int abgr) {
        return ((abgr & 0xFF) * 2 + (abgr >> 8 & 0xFF) * 5 + (abgr >> 16 & 0xFF)) / 8;
    }

    private void verify(Minecraft minecraft) {
        RenderWorldContext context = context();
        check.accept("portal: secondary world open", context != null);
        if (context == null) {
            return;
        }
        check.accept("portal: main framebuffer has stencil", minecraft.getMainRenderTarget().isStencilEnabled());
        check.accept("portal: one portal drawn (" + PortalRenderer.portalsDrawn + " drawn, "
                + PortalRenderer.portalsCulled + " culled)", PortalRenderer.portalsDrawn == 1);
        SecondaryWorldRenderer world = context.portalRenderer();
        TerrainRenderer terrain = world == null ? null : world.terrain();
        check.accept("portal: secondary terrain renderer exists", terrain != null);
        if (terrain == null) {
            return;
        }
        TerrainRenderer.Stats s = terrain.stats;
        check.accept("portal: secondary terrain is its own renderer", terrain != TerrainRenderer.primary());
        check.accept("portal: secondary sections visible (" + s.visible + " of " + s.known + ")", s.visible > 0);
        check.accept("portal: secondary quads drawn (" + s.quadsDrawn + ")", s.quadsDrawn > 0);
        check.accept("portal: secondary geometry uploaded (" + terrain.arenaUsedBytes() / 1024 + " KiB)", terrain.arenaUsedBytes() > 0);
        check.accept("portal: secondary frames drawn (" + world.framesDrawn + ")", world.framesDrawn > 0);
        check.accept("portal: secondary fog from its own dimension (end " + world.fog().end + ")", world.fog().end > 0.0F);
        check.accept("portal: no OpenGL errors (" + PortalRenderer.glErrors + " portal, " + terrain.glErrors + " terrain)",
                PortalRenderer.glErrors == 0 && terrain.glErrors == 0);
        TerrainRenderer primary = TerrainRenderer.primary();
        // 7.5: B's translucency is sorted for B's virtual camera, not the player's.
        TerrainRenderer.TranslucentAudit audit = terrain.auditTranslucency(world.position());
        check.accept(String.format(Locale.ROOT, "portal: secondary translucent sections sorted for its camera (%d sections, %d quads: %d out of order, %d draw order pairs, %d stale)",
                        audit.sections(), audit.quads(), audit.quadErrors(), audit.orderErrors(), audit.stale()),
                audit.sections() > 0 && audit.quadErrors() == 0 && audit.orderErrors() == 0 && audit.stale() == 0);
        check.accept("portal: player's terrain still drawn (" + (primary == null ? 0 : primary.stats.quadsDrawn) + " quads)",
                primary == null || primary.stats.quadsDrawn > 0);
    }

    /**
     * The portal is 2 × 3 blocks, 2 blocks ahead at eye height, so it covers the middle of the screen
     * (about 30–70 % of the width at 16:9) and never the outer edges.
     */
    private void compare(NativeImage open, NativeImage closed) {
        int w = open.getWidth();
        int h = open.getHeight();
        double inside = meanDifference(open, closed, w * 45 / 100, h * 40 / 100, w * 55 / 100, h * 60 / 100);
        double left = meanDifference(open, closed, w * 3 / 100, h * 60 / 100, w * 12 / 100, h * 90 / 100);
        double right = meanDifference(open, closed, w * 88 / 100, h * 60 / 100, w * 97 / 100, h * 90 / 100);
        check.accept(String.format(Locale.ROOT, "portal: pixels inside the portal change (mean difference %.1f)", inside), inside > 8.0);
        check.accept(String.format(Locale.ROOT, "portal: pixels outside the portal unchanged (mean difference %.1f / %.1f)", left, right),
                left < 4.0 && right < 4.0);
    }

    private static double meanDifference(NativeImage a, NativeImage b, int x0, int y0, int x1, int y1) {
        long sum = 0;
        long count = 0;
        for (int y = y0; y < y1; y++) {
            for (int x = x0; x < x1; x++) {
                int p = a.getPixelRGBA(x, y);
                int q = b.getPixelRGBA(x, y);
                for (int shift = 0; shift < 24; shift += 8) {
                    sum += Math.abs((p >> shift & 0xFF) - (q >> shift & 0xFF));
                }
                count += 3;
            }
        }
        return count == 0 ? 0.0 : (double) sum / count;
    }

    private boolean measure() {
        if (ticks == 1) {
            frames = 0;
            measureStart = System.nanoTime();
            counting = true;
            return false;
        }
        if (System.nanoTime() - measureStart >= MEASURE_NANOS) {
            counting = false;
            return true;
        }
        return false;
    }

    private double fps() {
        return frames / ((System.nanoTime() - measureStart) / 1.0e9);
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

    private final java.util.Map<net.minecraft.core.BlockPos, net.minecraft.world.level.block.state.BlockState> targetBlocks = new java.util.HashMap<>();

    /**
     * 7.5: B needs translucent geometry for the sorting check. Where the portal maps the eye (scaled by
     * the dimensions' coordinate scales), an air pocket 3 to 9 blocks ahead with a light blue stained glass wall
     * 6 blocks ahead; put back when the test ends.
     */
    private void placeGlassInTarget(Minecraft minecraft) {
        net.minecraft.server.MinecraftServer server = minecraft.getSingleplayerServer();
        if (server == null) {
            return;
        }
        double here = minecraft.level.dimensionType().coordinateScale();
        Vec3 eye = minecraft.player.getEyePosition();
        Vec3 look = minecraft.player.getLookAngle();
        Vec3 forward = new Vec3(look.x, 0.0, look.z).normalize();
        Vec3 right = new Vec3(-forward.z, 0.0, forward.x);
        server.submit(() -> {
            net.minecraft.server.level.ServerLevel level = server.getLevel(target);
            if (level == null) {
                return;
            }
            double scale = here / level.dimensionType().coordinateScale(); // as DebugViewports maps the eye
            Vec3 mapped = new Vec3(eye.x * scale, eye.y, eye.z * scale);
            for (int ahead = 3; ahead <= 9; ahead++) {
                for (int across = -3; across <= 3; across++) {
                    for (int up = -2; up <= 2; up++) {
                        net.minecraft.core.BlockPos pos = net.minecraft.core.BlockPos.containing(
                                mapped.add(forward.scale(ahead)).add(right.scale(across)).add(0.0, up, 0.0));
                        targetBlocks.putIfAbsent(pos, level.getBlockState(pos));
                        boolean glass = ahead == 6 && Math.abs(across) <= 2 && Math.abs(up) <= 1;
                        level.setBlock(pos, glass ? net.minecraft.world.level.block.Blocks.LIGHT_BLUE_STAINED_GLASS.defaultBlockState()
                                : net.minecraft.world.level.block.Blocks.AIR.defaultBlockState(), net.minecraft.world.level.block.Block.UPDATE_CLIENTS);
                    }
                }
            }
        }).join();
    }

    private void restoreTargetBlocks(Minecraft minecraft) {
        net.minecraft.server.MinecraftServer server = minecraft.getSingleplayerServer();
        if (server == null || targetBlocks.isEmpty()) {
            return;
        }
        var blocks = new java.util.HashMap<>(targetBlocks);
        targetBlocks.clear();
        server.execute(() -> {
            net.minecraft.server.level.ServerLevel level = server.getLevel(target);
            if (level != null) {
                blocks.forEach((pos, state) -> level.setBlock(pos, state, net.minecraft.world.level.block.Block.UPDATE_CLIENTS));
            }
        });
    }

    private void restore(Minecraft minecraft) {
        if (savedPortalScale >= 0) {
            com.NiceMan9018.AetherionCore.aetherion_core.AetherionConfig.setPortalRenderScale(savedPortalScale);
            savedPortalScale = -1;
        }
        restoreTargetBlocks(minecraft);
        minecraft.options.hideGui = savedHideGui;
        minecraft.options.pauseOnLostFocus = savedPause;
        pinnedPos = null;
        DebugViewports.close();
    }
}
