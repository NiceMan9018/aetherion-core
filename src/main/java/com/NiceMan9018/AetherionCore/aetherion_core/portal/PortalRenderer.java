package com.NiceMan9018.AetherionCore.aetherion_core.portal;

import com.NiceMan9018.AetherionCore.aetherion_core.shader.ShaderPackManager;
import com.NiceMan9018.AetherionCore.aetherion_core.shader.pipeline.HandPass;
import com.NiceMan9018.AetherionCore.aetherion_core.api.viewport.PortalShape;
import com.NiceMan9018.AetherionCore.aetherion_core.api.viewport.ViewportDescriptor;
import com.NiceMan9018.AetherionCore.aetherion_core.chunk.TerrainRenderer;
import com.NiceMan9018.AetherionCore.aetherion_core.nativepack.NativePacks;
import com.NiceMan9018.AetherionCore.aetherion_core.world.RenderWorldContext;
import com.NiceMan9018.AetherionCore.aetherion_core.world.WorldContextManager;
import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.logging.LogUtils;
import java.util.ArrayList;
import java.util.List;
import javax.annotation.Nullable;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.lwjgl.opengl.GL11C;
import org.slf4j.Logger;

/**
 * Stencil routing: draws secondary worlds into the player's frame, each
 * confined to its portal's pixels. Runs inside {@code LevelRenderer.renderLevel} after the player's
 * opaque terrain, entities and block entities, before its translucent pass. Per visible portal:
 * <ol>
 *   <li>portal surface, depth-tested against A, colour off: stencil ← portal bit;</li>
 *   <li>under the bit: B's sky at the far plane (depth := 1, so B starts with an empty depth range);</li>
 *   <li>under the bit: B's terrain and block entities, clipped at the exit plane;</li>
 *   <li>under the bit: portal surface again, colour off, depth ALWAYS: depth := portal plane, so A's
 *       water, particles and clouds in front of the portal still sort against it.</li>
 * </ol>
 * With a pack in Aetherion's own format 4 comes right after 1, and the pack draws B in between: {@link NativePacks#drawFar}.
 *
 * <p>
 * Up to 7 portals (one per secondary world; 3 stencil bits); recursion depth 0. Render thread only.
 */
public final class PortalRenderer {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final int MAX_PORTALS = 7;

    @Nullable
    private static PortalProgram program;
    private static boolean failed;
    private static boolean warnedNoStencil;

    private static final Matrix4f surfaceTransform = new Matrix4f();
    private static final float[] corners = new float[12];
    /** All of the screen, at the near plane. */
    private static final float[] SCREEN = {-1.0F, -1.0F, -1.0F, 1.0F, -1.0F, -1.0F, 1.0F, 1.0F, -1.0F, -1.0F, 1.0F, -1.0F};
    private static final Matrix4f SCREEN_TRANSFORM = new Matrix4f();
    private static final List<RenderWorldContext> drawn = new ArrayList<>(MAX_PORTALS);

    /** Portals drawn in the last frame, for the F3 screen and the self-test. */
    public static int portalsDrawn;
    public static int portalsCulled;
    public static int glErrors;

    private PortalRenderer() {
    }

    /**
     * Start of every world frame, portals or not: clears the per-frame counters, so code that runs
     * later in the frame (the shader pack's dimension flag) never sees last frame's stencil bits.
     */
    public static void beginFrame() {
        portalsDrawn = 0;
        portalsCulled = 0;
        PortalRim.beginFrame();
    }

    /** Called when the first viewport opens: the main framebuffer needs stencil bits from then on. */
    public static void ensureStencil(Minecraft minecraft) {
        RenderTarget main = minecraft.getMainRenderTarget();
        if (!main.isStencilEnabled()) {
            main.enableStencil();
            LOGGER.info("Enabled stencil on the main framebuffer for portal rendering");
        }
    }

    private static boolean inView(RenderWorldContext context, Frustum viewerFrustum, Vec3 eye) {
        ViewportDescriptor descriptor = context.steeringDescriptor();
        return descriptor != null && (descriptor.shape() instanceof PortalShape.Around
                || facesViewer(descriptor.shape().surface(), eye) && viewerFrustum.isVisible(bounds(descriptor.shape().surface())));
    }

    /** How far on the camera's side of the opening the player's world still shows: half the portal's frame. */
    private static final double FRAME = 0.5;
    /** Stencil of what is around the opening the camera is through; the other portals count from 1. */
    private static final int AROUND_BIT = 0x80;
    /** While the camera is through a portal ({@link PortalShape.Around}): the plane before which the player's world is left out. */
    @Nullable
    private static float[] viewerClip;
    private static Vec3 viewerOrigin = Vec3.ZERO;
    private static Vec3 clipFrom = Vec3.ZERO;

    private static boolean around(RenderWorldContext context) {
        ViewportDescriptor descriptor = context.steeringDescriptor();
        return descriptor != null && descriptor.shape() instanceof PortalShape.Around;
    }

    /** Start of the frame: whether the camera is through a portal. */
    public static void placeViewer(Camera viewer) {
        viewerClip = null;
        if (failed || !WorldContextManager.secondaryActive()) {
            return;
        }
        for (RenderWorldContext context : WorldContextManager.get().secondaries()) {
            if (around(context)) {
                PortalShape.Rect opening = context.steeringDescriptor().shape().surface();
                Vec3 away = opening.normal().scale(-1.0);
                clipFrom = viewer.getPosition();
                Vec3 to = opening.center().subtract(clipFrom);
                viewerClip = new float[]{(float) away.x, (float) away.y, (float) away.z, (float) (FRAME - away.dot(to))};
                viewerOrigin = opening.center().add(away.scale(0.6));
                return;
            }
        }
    }

    /** Camera-relative, as for the terrain; null while the camera is in the player's world. */
    @Nullable
    public static float[] viewerClip() {
        return viewerClip;
    }

    /** From where to search for the terrain that shows: the opening, when the camera is behind it. */
    public static Vec3 searchOrigin(Vec3 camera) {
        return viewerClip == null ? camera : viewerOrigin;
    }

    /** Whether all of this box of the player's world is on the camera's side of the opening it looks through. */
    public static boolean beforeOpening(AABB box) {
        float[] plane = viewerClip;
        if (plane == null) {
            return false;
        }
        double x = (plane[0] > 0.0F ? box.maxX : box.minX) - clipFrom.x;
        double y = (plane[1] > 0.0F ? box.maxY : box.minY) - clipFrom.y;
        double z = (plane[2] > 0.0F ? box.maxZ : box.minZ) - clipFrom.z;
        return plane[0] * x + plane[1] * y + plane[2] * z + plane[3] < 0.0;
    }

    /** How far a place in the player's world is behind the surface the camera looks through; below 0 it is not in the picture. Only with a {@link #viewerClip}. */
    public static double behindSurface(double x, double y, double z) {
        float[] plane = viewerClip;
        return plane[0] * (x - clipFrom.x) + plane[1] * (y - clipFrom.y) + plane[2] * (z - clipFrom.z) + plane[3] - FRAME;
    }

    /** Portals nearer than this are kept ready while the player looks elsewhere. */
    private static final double NEAR = 16.0;

    private static void prepareUnseen(Minecraft minecraft, RenderWorldContext context, Camera viewer) {
        ViewportDescriptor descriptor = context.steeringDescriptor();
        PortalShape.Rect rect = descriptor == null ? null : descriptor.shape().surface();
        if (rect != null && rect.center().distanceToSqr(viewer.getPosition()) < NEAR * NEAR) {
            renderer(minecraft, context, viewer).prepareUnseen(minecraft, rect, descriptor.transform(), drawRadius(descriptor));
        }
    }

    private static SecondaryWorldRenderer renderer(Minecraft minecraft, RenderWorldContext context, Camera viewer) {
        SecondaryWorldRenderer world = context.portalRenderer();
        if (world == null) {
            world = new SecondaryWorldRenderer(minecraft, context);
            context.setPortalRenderer(world);
        }
        context.updateCamera(viewer); // this frame's camera, not the one from the frame event
        return world;
    }

    private static int drawRadius(ViewportDescriptor descriptor) {
        // The outermost stored ring only provides neighbours for meshing (like vanilla, where the
        // server sends one chunk more than the client draws), so B is drawn one chunk short of it.
        int drawRadius = Math.max(1, descriptor.renderDistance() - 1);
        int cap = com.NiceMan9018.AetherionCore.aetherion_core.AetherionConfig.portalDistanceCap;
        if (cap > 0) {
            drawRadius = Math.min(drawRadius, cap); // 8.1: Video Settings, Portals tab
        }
        return drawRadius;
    }

    /** The world's renderer, with this frame's camera and command lists; null when it has nothing to draw. */
    @Nullable
    private static SecondaryWorldRenderer prepared(Minecraft minecraft, RenderWorldContext context, Camera viewer,
                                                   Matrix4f viewModelView, Matrix4f projection, float partialTick) {
        ViewportDescriptor descriptor = context.steeringDescriptor();
        SecondaryWorldRenderer world = renderer(minecraft, context, viewer);
        int drawRadius = drawRadius(descriptor);
        return world.prepare(minecraft, viewer, descriptor.shape(), descriptor.transform(), drawRadius, viewModelView, projection, partialTick)
                ? world : null;
    }

    /**
     * Start of the frame, before the player's world. Under a shader pack a world in another dimension is drawn on its
     * own now, with its dimension's programs from shadows to tone mapping ({@link PortalPictures}); {@link #render}
     * then only puts the picture into the portal. Each world has a pipeline; those whose
     * pipeline is not ready yet, are drawn into the player's world's G-buffer as before.
     */
    public static void drawAhead(Minecraft minecraft, Camera viewer, Matrix4f viewModelView, Matrix4f projection, float partialTick) {
        PortalPictures.beginFrame();
        WorldContextManager manager = WorldContextManager.get();
        List<RenderWorldContext> worlds = new ArrayList<>(manager.secondaries());
        Vec3 eye = viewer.getPosition();
        worlds.sort(java.util.Comparator.comparingDouble(context -> context.steeringDescriptor() == null ? Double.MAX_VALUE
                : around(context) ? -1.0 : context.steeringDescriptor().shape().center().distanceToSqr(eye)));
        if (failed || !minecraft.getMainRenderTarget().isStencilEnabled()
                || !com.NiceMan9018.AetherionCore.aetherion_core.shader.pipeline.PackPipelines.prepareFar(minecraft,
                worlds.stream().map(RenderWorldContext::level).toList())) {
            return;
        }
        Frustum frustum = new Frustum(viewModelView, projection);
        frustum.prepare(eye.x, eye.y, eye.z);
        TerrainRenderer terrain = TerrainRenderer.primary();
        worlds.removeIf(context -> {
            if (!inView(context, frustum, eye)) {
                return true;
            }
            AABB box = bounds(context.steeringDescriptor().shape().surface()).inflate(0.5);
            return !around(context) && terrain != null && terrain.boxOccluded(box.minX, box.minY, box.minZ, box.maxX, box.maxY, box.maxZ);
        });
        for (RenderWorldContext context : worlds) {
            if (!com.NiceMan9018.AetherionCore.aetherion_core.shader.pipeline.PackPipelines.farReady(context.level())) {
                continue;
            }
            SecondaryWorldRenderer world = prepared(minecraft, context, viewer, viewModelView, projection, partialTick);
            if (world != null && world.packDraws()) {
                PortalPictures.draw(minecraft, context, world.fog().color,
                        () -> world.drawPicture(minecraft, viewer, viewModelView, projection, partialTick));
            }
        }
    }

    /**
     * End of the frame, after the pack's last pass: the pictures over the portals, except where something is in front, and the
     * shining edges of those that are just opening.
     */
    public static void drawPictures(Minecraft minecraft) {
        boolean pictures = PortalPictures.place(minecraft.getMainRenderTarget());
        if (PortalRim.draw(minecraft.getMainRenderTarget()) || pictures) {
            restoreState();
        }
    }

    /**
     * Entry point from {@code LevelRendererMixin}.
     *
     * @param viewModelView the player's camera rotation ({@code renderLevel}'s frustum matrix)
     */
    public static void render(Minecraft minecraft, Camera viewer, Frustum viewerFrustum, Matrix4f viewModelView,
                              Matrix4f projection, float partialTick) {
        portalsDrawn = 0;
        portalsCulled = 0;
        drawn.clear();
        if (failed || !minecraft.getMainRenderTarget().isStencilEnabled()) {
            if (!warnedNoStencil && !failed) {
                warnedNoStencil = true;
                LOGGER.warn("Main framebuffer has no stencil buffer; portals are not drawn");
            }
            return;
        }
        WorldContextManager manager = WorldContextManager.get();
        Vec3 eye = viewer.getPosition();
        for (RenderWorldContext context : manager.secondaries()) {
            ViewportDescriptor descriptor = context.steeringDescriptor();
            if (descriptor == null || drawn.size() == MAX_PORTALS) {
                continue;
            }
            if (!inView(context, viewerFrustum, eye)) {
                portalsCulled++;
                prepareUnseen(minecraft, context, viewer);
                continue;
            }
            if (context.reveal() <= 0.0F) {
                // Not to be seen yet, but all of it made ready for when it is.
                if (PortalPictures.of(context) == null) {
                    prepared(minecraft, context, viewer, viewModelView, projection, partialTick);
                }
                continue;
            }
            if (around(context)) {
                drawn.addFirst(context); // the other portals only show through its opening
            } else {
                drawn.add(context);
            }
        }
        if (drawn.isEmpty()) {
            return;
        }
        try {
            if (program == null) {
                program = new PortalProgram();
            }
            drawPortals(minecraft, viewer, viewModelView, projection, partialTick);
        } catch (RuntimeException e) {
            failed = true;
            LOGGER.error("Portal rendering failed; portals are disabled until restart", e);
            PortalScale.abort();
            restoreState();
        }
        if (TerrainRenderer.CHECK_GL_ERRORS) {
            int error;
            while ((error = GL11C.glGetError()) != GL11C.GL_NO_ERROR) {
                if (glErrors++ < 5) {
                    LOGGER.error("GL error 0x{} after portal rendering", Integer.toHexString(error));
                }
            }
        }
    }

    private static void drawPortals(Minecraft minecraft, Camera viewer, Matrix4f viewModelView, Matrix4f projection,
                                    float partialTick) {
        Vec3 eye = viewer.getPosition();
        boolean ownPack = NativePacks.drawsWorlds();
        surfaceTransform.set(NativePacks.shifted(projection)).mul(viewModelView);
        if (ownPack) {
            minecraft.getMainRenderTarget().bindWrite(true);
        }

        GL11C.glEnable(GL11C.GL_STENCIL_TEST);
        GlStateManager._stencilMask(0xFF);
        GlStateManager._clearStencil(0);
        RenderSystem.clear(GL11C.GL_STENCIL_BUFFER_BIT, Minecraft.ON_OSX);

        int count = 0;
        for (RenderWorldContext context : drawn) {
            count++;
            ViewportDescriptor descriptor = context.steeringDescriptor();
            PortalShape.Rect rect = descriptor.shape().surface();
            boolean around = descriptor.shape() instanceof PortalShape.Around;
            int bit = around ? AROUND_BIT : count;
            RenderTarget picture = PortalPictures.of(context);
            SecondaryWorldRenderer world = picture != null ? context.portalRenderer()
                    : prepared(minecraft, context, viewer, viewModelView, projection, partialTick);
            if (world == null) {
                continue;
            }
            surfaceCorners(rect, eye);
            float open = context.reveal();
            float[] outline = PortalOpening.outline(rect, eye, open);
            if (open < 1.0F && context.glow() != 0 && !ownPack) {
                PortalRim.add(rect, eye, surfaceTransform, open, context.glow());
            }
            RenderSystem.disableBlend();
            RenderSystem.disableCull();

            // 1. Mark the portal's visible pixels.
            GL11C.glEnable(GL11C.GL_STENCIL_TEST);
            GlStateManager._stencilMask(0xFF);
            RenderSystem.enableDepthTest();
            RenderSystem.depthFunc(GL11C.GL_LEQUAL);
            RenderSystem.depthMask(false);
            RenderSystem.colorMask(false, false, false, false);
            GlStateManager._stencilFunc(GL11C.GL_ALWAYS, bit, 0xFF);
            GlStateManager._stencilOp(GL11C.GL_KEEP, GL11C.GL_KEEP, GL11C.GL_REPLACE);
            if (around) {
                // All of the screen, then not the opening: whatever of the player's world is before either is left out.
                RenderSystem.depthFunc(GL11C.GL_ALWAYS);
                program.drawSurface(SCREEN, SCREEN_TRANSFORM);
                GlStateManager._stencilFunc(GL11C.GL_ALWAYS, 0, 0xFF);
                program.drawSurface(outline, surfaceTransform);
            } else {
                GlStateManager._stencilFunc(GL11C.GL_EQUAL, bit, AROUND_BIT); // not around an opening
                program.drawSurface(outline, surfaceTransform);
            }
            float[] quad = around ? SCREEN : outline;
            Matrix4f quadTransform = around ? SCREEN_TRANSFORM : surfaceTransform;

            if (ownPack) {
                portalDepth(quad, quadTransform, bit); // at once: the pack tests what it draws of B against a depth buffer of its own
                RenderSystem.colorMask(true, true, true, true);
                PortalProgram.restoreVanillaState();
                world.drawInto(minecraft, viewer, viewModelView, projection, partialTick, bit);
                portalsDrawn++;
                continue;
            }

            if (around && picture != null) {
                // The picture covers it all in the end. Until then A stays there: a pack that adapts to the brightness of the
                // screen (Bliss) would take B's for that of A, and A's depth is what its other passes expect.
                PortalPictures.cover(picture, quad, quadTransform, bit);
                PortalProgram.restoreVanillaState();
                portalsDrawn++;
                continue;
            }

            // 2. B's sky; depth := far plane inside the portal. 8.3: at a reduced Portal Render Scale,
            // 2 and 3 draw into a smaller offscreen target, stretched into the portal's pixels after.
            RenderTarget main = minecraft.getMainRenderTarget();
            boolean scaled = picture == null && PortalScale.begin(main, around ? SCREEN : corners, quadTransform, world.packDraws());
            GlStateManager._stencilFunc(GL11C.GL_EQUAL, bit, 0xFF);
            GlStateManager._stencilOp(GL11C.GL_KEEP, GL11C.GL_KEEP, GL11C.GL_KEEP);
            RenderSystem.colorMask(true, true, true, true);
            RenderSystem.depthMask(true);
            RenderSystem.depthFunc(GL11C.GL_ALWAYS);
            if (picture != null) {
                // Seen only through what is translucent in front of the portal; drawPictures does the rest.
                PortalPictures.intoGbuffer(main, picture, quad, quadTransform, bit);
            } else {
                world.drawSky(program, projection, partialTick);
                PortalProgram.restoreVanillaState();

                // 3. B itself.
                RenderSystem.depthFunc(GL11C.GL_LEQUAL);
                world.drawWorld(minecraft, viewer, projection, partialTick, bit);
            }
            if (scaled) {
                PortalScale.end(main, bit);
            }

            // 4. In a pack's G-buffer the world around an opening keeps its own depth, to be lit.
            if (!around || !world.packDraws()) {
                portalDepth(quad, quadTransform, bit);
            }
            PortalProgram.restoreVanillaState();
            portalsDrawn++;
        }
        restoreState();
        PortalScale.releaseIfUnused();
        NativePacks.afterPortals();
    }

    /**
     * Depth := portal plane, so A's translucent pass sorts against the surface. Around an opening it is the screen itself:
     * nothing of A is in front.
     *
     * <p>A shader pack's hand is drawn afterwards into the same depth, in a slice of its own in front of the world: a surface
     * nearer than that (the screen itself, or a portal the camera all but touches) would leave no hands on the screen.
     */
    private static void portalDepth(float[] quad, Matrix4f quadTransform, int bit) {
        RenderSystem.disableBlend();
        RenderSystem.disableCull();
        RenderSystem.enableDepthTest();
        RenderSystem.colorMask(false, false, false, false);
        RenderSystem.depthMask(true);
        RenderSystem.depthFunc(GL11C.GL_ALWAYS);
        GlStateManager._stencilFunc(GL11C.GL_EQUAL, bit, 0xFF);
        GlStateManager._stencilOp(GL11C.GL_KEEP, GL11C.GL_KEEP, GL11C.GL_KEEP);
        boolean packHand = NativePacks.isActive() || ShaderPackManager.current() != null;
        program.keepBehind(packHand ? HIND_EDGE_OF_HANDS : 0.0F);
        program.drawSurface(quad, quadTransform);
        program.keepBehind(0.0F);
    }

    /** Just behind the farthest depth of a pack's hand. */
    private static final float HIND_EDGE_OF_HANDS = 0.5F + 0.5F * HandPass.HAND_DEPTH + 1.0E-4F;

    private static void restoreState() {
        GlStateManager._stencilFunc(GL11C.GL_ALWAYS, 0, 0xFF);
        GlStateManager._stencilOp(GL11C.GL_KEEP, GL11C.GL_KEEP, GL11C.GL_KEEP);
        GL11C.glDisable(GL11C.GL_STENCIL_TEST);
        GlClip.disable();
        RenderSystem.colorMask(true, true, true, true);
        RenderSystem.depthMask(true);
        RenderSystem.depthFunc(GL11C.GL_LEQUAL);
        RenderSystem.enableDepthTest();
        RenderSystem.enableCull();
        PortalProgram.restoreVanillaState();
    }

    /** The surface is one-sided: seen from behind (or edge-on) the portal shows nothing. */
    private static boolean facesViewer(PortalShape.Rect rect, Vec3 eye) {
        return eye.subtract(rect.center()).dot(rect.normal()) > 1.0E-3;
    }

    private static AABB bounds(PortalShape.Rect rect) {
        Vec3 halfRight = rect.right().scale(rect.width() * 0.5);
        Vec3 halfUp = rect.up().scale(rect.height() * 0.5);
        Vec3 extent = new Vec3(Math.abs(halfRight.x) + Math.abs(halfUp.x), Math.abs(halfRight.y) + Math.abs(halfUp.y),
                Math.abs(halfRight.z) + Math.abs(halfUp.z));
        return new AABB(rect.center().subtract(extent), rect.center().add(extent)).inflate(0.01);
    }

    /** Fan-ordered corners of the surface, relative to the viewer's eye. */
    private static void surfaceCorners(PortalShape.Rect rect, Vec3 eye) {
        Vec3 c = rect.center().subtract(eye);
        Vec3 r = rect.right().scale(rect.width() * 0.5);
        Vec3 u = rect.up().scale(rect.height() * 0.5);
        put(0, c.subtract(r).subtract(u));
        put(1, c.add(r).subtract(u));
        put(2, c.add(r).add(u));
        put(3, c.subtract(r).add(u));
    }

    private static void put(int i, Vec3 v) {
        corners[i * 3] = (float) v.x;
        corners[i * 3 + 1] = (float) v.y;
        corners[i * 3 + 2] = (float) v.z;
    }

    /** The worlds change places: nothing of the last frame's pictures is of use, the programs are. */
    public static void forgetPictures() {
        PortalPictures.beginFrame();
    }

    /** Frees the GL program, e.g. when the last world closes. */
    public static void releaseProgram() {
        if (program != null) {
            program.close();
            program = null;
        }
        PortalPictures.release();
        PortalRim.release();
    }
}
