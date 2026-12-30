package com.NiceMan9018.AetherionCore.aetherion_core.nativepack;

import com.NiceMan9018.AetherionCore.aetherion_core.chunk.TerrainRenderer;
import com.NiceMan9018.AetherionCore.aetherion_core.shader.pipeline.FramebufferBinding;
import com.NiceMan9018.AetherionCore.aetherion_core.shader.target.PixelUnpack;
import com.NiceMan9018.AetherionCore.aetherion_core.shader.uniform.UniformValues;
import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import java.nio.ByteBuffer;
import java.util.List;
import javax.annotation.Nullable;
import net.minecraft.world.phys.Vec3;
import org.joml.FrustumIntersection;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.lwjgl.opengl.GL11C;
import org.lwjgl.opengl.GL12C;
import org.lwjgl.opengl.GL14C;
import org.lwjgl.opengl.GL30C;
import org.lwjgl.opengl.GL32C;
import org.lwjgl.opengl.GL33C;

/**
 * The world as the sun or the moon sees it, in a few maps around the camera: small and sharp close by, wide and
 * coarse far away. A map is drawn once and then used for as long as nothing in it has changed enough to see, so
 * most frames pay for the closest one only. Each map remembers where the camera was when it was drawn.
 */
final class ShadowCascades implements AutoCloseable {
    /** The camera may move this part of a map's radius before it is drawn again. */
    private static final float MARGIN = 0.125F;
    /** Things this far towards the light still cast shadows; nearer than the map's own depth they are flattened onto it. */
    private static final float CASTER_REACH = 512.0F;

    private static final class Cascade {
        final PackManifest.Cascade settings;
        final int framebuffer;
        final Matrix4f view = new Matrix4f();
        final Matrix4f projection = new Matrix4f();
        final Vector3f toLight = new Vector3f();
        Vec3 origin = Vec3.ZERO;
        float radius;
        float depth;
        int age;
        int version;
        boolean drawn;
        boolean due;

        Cascade(PackManifest.Cascade settings, int framebuffer) {
            this.settings = settings;
            this.framebuffer = framebuffer;
        }
    }

    private final int size;
    private final Cascade[] cascades;
    private final int texture = GL11C.glGenTextures();
    private final int compareSampler = GL33C.glGenSamplers();
    private final CascadeEntities entities = new CascadeEntities();
    private final Matrix4f scratch = new Matrix4f();
    private final Matrix4f casters = new Matrix4f();
    private final FrustumIntersection sides = new FrustumIntersection();
    private int framebuffer;
    /** For the self-test and the benchmark: maps drawn since start, per cascade. */
    final int[] drawnMaps;
    final int[] lastSections;

    ShadowCascades(PackManifest.Shadows settings) {
        size = settings.size();
        List<PackManifest.Cascade> declared = settings.cascades();
        PackTextures.bind(PackTextures.SHADOW_DEPTH_UNIT, GL30C.GL_TEXTURE_2D_ARRAY, texture);
        try (PixelUnpack ignored = PixelUnpack.tight()) {
            GL12C.glTexImage3D(GL30C.GL_TEXTURE_2D_ARRAY, 0, GL14C.GL_DEPTH_COMPONENT16, size, size, declared.size(), 0,
                    GL11C.GL_DEPTH_COMPONENT, GL11C.GL_FLOAT, (ByteBuffer) null);
        }
        GL11C.glTexParameteri(GL30C.GL_TEXTURE_2D_ARRAY, GL12C.GL_TEXTURE_MAX_LEVEL, 0);
        PackTextures.parameters(GL30C.GL_TEXTURE_2D_ARRAY, GL11C.GL_NEAREST);
        PackTextures.restoreUnit();
        // The same texture through this sampler answers "how much of this is lit", smoothed over four texels.
        GL33C.glSamplerParameteri(compareSampler, GL11C.GL_TEXTURE_MIN_FILTER, GL11C.GL_LINEAR);
        GL33C.glSamplerParameteri(compareSampler, GL11C.GL_TEXTURE_MAG_FILTER, GL11C.GL_LINEAR);
        GL33C.glSamplerParameteri(compareSampler, GL11C.GL_TEXTURE_WRAP_S, GL12C.GL_CLAMP_TO_EDGE);
        GL33C.glSamplerParameteri(compareSampler, GL11C.GL_TEXTURE_WRAP_T, GL12C.GL_CLAMP_TO_EDGE);
        GL33C.glSamplerParameteri(compareSampler, GL14C.GL_TEXTURE_COMPARE_MODE, GL30C.GL_COMPARE_REF_TO_TEXTURE);
        GL33C.glSamplerParameteri(compareSampler, GL14C.GL_TEXTURE_COMPARE_FUNC, GL11C.GL_LEQUAL);
        cascades = new Cascade[declared.size()];
        for (int i = 0; i < cascades.length; i++) {
            int fbo = GL30C.glGenFramebuffers();
            try (BoundFramebuffer ignored = BoundFramebuffer.of(fbo)) {
                GL30C.glFramebufferTextureLayer(GL30C.GL_FRAMEBUFFER, GL30C.GL_DEPTH_ATTACHMENT, texture, 0, i);
                GL11C.glDrawBuffer(GL11C.GL_NONE);
                GL11C.glReadBuffer(GL11C.GL_NONE);
            }
            cascades[i] = new Cascade(declared.get(i), fbo);
        }
        drawnMaps = new int[cascades.length];
        lastSections = new int[cascades.length];
    }

    int texture() {
        return texture;
    }

    int compareSampler() {
        return compareSampler;
    }

    /** What the current shadow draws go into. */
    int framebuffer() {
        return framebuffer;
    }

    /** Decides which maps have to be drawn again, and tells the shaders where all of them are. */
    void prepare(Vec3 camera, Vector3f toLight, Vector3f skyAxis, float viewDistance, int terrainVersion, FrameBlock frame) {
        boolean spent = false; // of the maps that are not drawn every frame, one per frame
        for (int i = 0; i < cascades.length; i++) {
            Cascade c = cascades[i];
            float radius = Math.min(c.settings.radius(), Math.max(viewDistance, 16.0F));
            float texel = 2.0F * radius / size;
            double moved = camera.distanceTo(c.origin);
            float turned = c.toLight.distance(toLight); // the angle, for angles this small
            boolean useless = !c.drawn || radius != c.radius || moved > 2.0F * MARGIN * radius || turned > 0.02F;
            boolean changed = c.version != terrainVersion || moved > MARGIN * radius || turned * radius > 0.5F * texel;
            c.age++;
            c.due = useless || c.settings.every() == 1 || changed && !spent && c.age >= c.settings.every();
            if (c.due) {
                spent |= c.settings.every() > 1;
                aim(c, camera, toLight, skyAxis, radius);
                c.version = terrainVersion;
                c.age = 0;
                c.drawn = true;
            }
            // From positions relative to the camera now: to the camera then, to the map, to 0..1.
            scratch.scaling(0.5F).setTranslation(0.5F, 0.5F, 0.5F).mul(c.projection).mul(c.view)
                    .translate((float) (camera.x - c.origin.x), (float) (camera.y - c.origin.y), (float) (camera.z - c.origin.z));
            frame.cascade(i, scratch, texel, 2.0F * c.depth, radius * (1.0F - MARGIN));
        }
    }

    /**
     * Turns the map towards the light. Its columns run along the axis the sun turns around, and its texels stay at
     * the same places in the world while the camera moves, or the edges of shadows would crawl.
     */
    private void aim(Cascade c, Vec3 camera, Vector3f toLight, Vector3f skyAxis, float radius) {
        Vector3f x = new Vector3f(skyAxis).cross(toLight);
        if (x.lengthSquared() < 1.0E-6F) {
            x.set(1.0F, 0.0F, 0.0F);
        }
        x.normalize();
        Vector3f y = new Vector3f(toLight).cross(x).normalize();
        double texel = 2.0 * radius / size;
        double alongX = x.x * camera.x + x.y * camera.y + x.z * camera.z;
        double alongY = y.x * camera.x + y.y * camera.y + y.z * camera.z;
        c.view.identity()
                .m00(x.x).m10(x.y).m20(x.z).m30((float) (alongX - Math.floor(alongX / texel) * texel))
                .m01(y.x).m11(y.y).m21(y.z).m31((float) (alongY - Math.floor(alongY / texel) * texel))
                .m02(toLight.x).m12(toLight.y).m22(toLight.z);
        c.radius = radius;
        c.depth = radius * 1.5F;
        c.projection.setOrtho(-radius, radius, -radius, radius, -c.depth, c.depth);
        c.toLight.set(toLight);
        c.origin = camera;
    }

    void forget() {
        for (Cascade c : cascades) {
            c.drawn = false;
        }
    }

    /**
     * Draws the maps {@link #prepare} found due. The caller has the pipeline's shadow programs in place.
     *
     * @param seen the picture these shadows are for: a map drawn every frame leaves out what cannot cast a shadow
     *             into it. Null: draw everything
     */
    void draw(TerrainRenderer terrain, Vec3 camera, float partialTick, NativePipeline pipeline, @Nullable UniformValues seen) {
        boolean clamped = false;
        for (int i = 0; i < cascades.length; i++) {
            Cascade c = cascades[i];
            if (!c.due) {
                continue;
            }
            c.due = false;
            if (!clamped) {
                clamped = true;
                GL11C.glEnable(GL32C.GL_DEPTH_CLAMP);
                GlStateManager._viewport(0, 0, size, size);
            }
            framebuffer = c.framebuffer;
            GlStateManager._glBindFramebuffer(GL30C.GL_FRAMEBUFFER, framebuffer);
            solidState();
            GL30C.glClearBufferfv(GL11C.GL_DEPTH, 0, new float[] {1.0F});
            casters.setOrtho(-c.radius, c.radius, -c.radius, c.radius, -c.depth - CASTER_REACH, c.depth);
            sides.set(scratch.set(casters).mul(c.view));
            boolean limited = seen != null && c.settings.every() == 1;
            terrain.limitCascade(limited ? seen.modelView : null, limited ? seen.projection : null, c.view);
            lastSections[i] = terrain.drawCascade(camera, sides, c.toLight, c.view, c.projection, pipeline.shadowTerrain(false),
                    pipeline.shadowTerrain(true));
            if (c.settings.entities()) {
                entities.draw(c.view, c.projection, casters, camera, partialTick, terrain);
            }
            drawnMaps[i]++;
        }
        if (clamped) {
            GL11C.glDisable(GL32C.GL_DEPTH_CLAMP);
            RenderSystem.disablePolygonOffset();
        }
    }

    private static void solidState() {
        RenderSystem.enableDepthTest();
        RenderSystem.depthFunc(GL11C.GL_LEQUAL);
        RenderSystem.depthMask(true);
        RenderSystem.disableBlend();
        RenderSystem.enableCull();
        // Surfaces nearly along the light would shade themselves; pushed back with their slope they do not.
        RenderSystem.enablePolygonOffset();
        RenderSystem.polygonOffset(1.5F, 2.0F);
    }

    @Override
    public void close() {
        entities.close();
        for (Cascade c : cascades) {
            FramebufferBinding.delete(c.framebuffer);
        }
        GL33C.glDeleteSamplers(compareSampler);
        GL11C.glDeleteTextures(texture);
    }
}
