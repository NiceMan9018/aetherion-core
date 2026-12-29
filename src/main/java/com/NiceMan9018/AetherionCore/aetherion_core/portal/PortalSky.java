package com.NiceMan9018.AetherionCore.aetherion_core.portal;

import com.NiceMan9018.AetherionCore.aetherion_core.chunk.FogParams;
import com.NiceMan9018.AetherionCore.aetherion_core.mixin.accessor.LevelRendererAccessor;
import com.NiceMan9018.AetherionCore.aetherion_core.world.ContextScope;
import com.mojang.blaze3d.shaders.FogShape;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexBuffer;
import com.mojang.logging.LogUtils;
import javax.annotation.Nullable;
import net.minecraft.client.Camera;
import net.minecraft.client.CloudStatus;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Vector4d;
import org.slf4j.Logger;

/**
 * The real sky of a secondary world: sun, moon, stars, sunrise, End sky, clouds, rain and snow, drawn by vanilla's
 * {@code LevelRenderer} with its level swapped, so dimensions with their own sky (from mods too) work.
 * What vanilla reads from elsewhere, the camera's position and the fog colour, comes from here while
 * a pass runs ({@code LevelRendererSkyMixin}, {@code FogRendererMixin}). One per secondary world,
 * which keeps its own cloud mesh. Not used under a shader pack. Render thread only.
 */
public final class PortalSky implements AutoCloseable {
    private static final Logger LOGGER = LogUtils.getLogger();

    @Nullable
    private static Vec3 position;
    @Nullable
    private static float[] fogColor;

    private boolean failed;
    private boolean weatherFailed;
    /** The exit plane while rain or snow is drawn, at the height of the exit: x, z and distance. */
    @Nullable
    private static double[] exitColumns;
    /** Times rain or snow behind a portal was drawn (self-test). */
    public static long weatherDraws;
    private static final FogParams saved = new FogParams();
    private final FogParams current = new FogParams();
    // This world's cloud mesh and what it was built for (LevelRenderer's fields).
    @Nullable
    private VertexBuffer cloudBuffer;
    private boolean generateClouds = true;
    private int cloudX = Integer.MIN_VALUE;
    private int cloudY = Integer.MIN_VALUE;
    private int cloudZ = Integer.MIN_VALUE;
    private Vec3 cloudColor = Vec3.ZERO;
    @Nullable
    private CloudStatus cloudsType;

    /** Where the eye is, for the sky pass that is running; null for the player's own world. */
    @Nullable
    public static Vec3 position() {
        return position;
    }

    @Nullable
    public static float[] fogColor() {
        return fogColor;
    }

    /** False after a failure: the world then gets the plain gradient. */
    boolean available() {
        return !failed;
    }

    /** Over a background of this world's fog colour, at the far plane. The stencil test is the caller's. */
    void draw(Minecraft minecraft, ClientLevel level, Camera camera, Matrix4f view, Matrix4f projection, FogParams fog,
              int radius, float partialTick) {
        Vec3 eye = camera.getPosition();
        boolean foggy = level.effects().isFoggyAt(Mth.floor(eye.x), Mth.floor(eye.y));
        // As FogRenderer sets the fog up for the sky.
        Runnable skyFog = () -> {
            RenderSystem.setShaderFogStart(0.0F);
            RenderSystem.setShaderFogEnd(Math.max(radius * 16.0F, 32.0F));
            RenderSystem.setShaderFogShape(FogShape.CYLINDER);
        };
        run(minecraft, level, eye, fog, () -> {
            RenderSystem.setShader(GameRenderer::getPositionShader);
            minecraft.levelRenderer.renderSky(view, projection, partialTick, camera, foggy, skyFog);
        });
    }

    void drawClouds(Minecraft minecraft, ClientLevel level, Vec3 eye, Matrix4f view, Matrix4f projection, FogParams fog,
                    float partialTick) {
        // Fabulous graphics draws clouds into a target of its own, which has no portal stencil.
        if (failed || minecraft.options.getCloudsType() == CloudStatus.OFF || Minecraft.useShaderTransparency()
                || Float.isNaN(level.effects().getCloudHeight())) {
            return;
        }
        current.set(fog);
        // The clouds go on past the terrain that is streamed.
        float far = Math.max(fog.end, minecraft.options.getEffectiveRenderDistance() * 16.0F);
        current.start += far - current.end;
        current.end = far;
        LevelRendererAccessor renderer = (LevelRendererAccessor) minecraft.levelRenderer;
        swapClouds(renderer);
        try {
            run(minecraft, level, eye, current, () -> minecraft.levelRenderer.renderClouds(new PoseStack(), view, projection,
                    partialTick, eye.x, eye.y, eye.z));
        } finally {
            swapClouds(renderer);
        }
    }

    /**
     * Rain and snow. Vanilla draws them in the columns around the viewer; here those around the exit's point nearest to
     * the eye, as for someone standing in the portal, or there would be none in a portal ten blocks away.
     */
    void drawWeather(Minecraft minecraft, ClientLevel level, Vec3 eye, Vec3 around, Vector4d exit, Matrix4f view, FogParams fog,
                     float partialTick) {
        if (weatherFailed) {
            return;
        }
        // A floor or ceiling portal has no columns behind it.
        exitColumns = Math.abs(exit.y) > 0.9 ? null : new double[]{exit.x, exit.z, exit.y * around.y + exit.w};
        try {
            run(minecraft, level, eye, fog, () -> {
                RenderSystem.getModelViewStack().mul(view)
                        .translate((float) (around.x - eye.x), (float) (around.y - eye.y), (float) (around.z - eye.z));
                RenderSystem.applyModelViewMatrix();
                RenderSystem.depthMask(false);
                ((LevelRendererAccessor) minecraft.levelRenderer).aetherion$renderSnowAndRain(minecraft.gameRenderer.lightTexture(),
                        partialTick, around.x, around.y, around.z);
            }, e -> {
                weatherFailed = true;
                LOGGER.error("Drawing the weather of {} through a portal failed; it is left out", level.dimension().location(), e);
            });
            if (level.getRainLevel(partialTick) > 0.0F) {
                weatherDraws++;
            }
        } finally {
            exitColumns = null;
        }
    }

    /** From {@code LevelRendererWeatherMixin}: whether a column is on the viewer's side of the exit. */
    public static boolean columnHidden(int x, int z) {
        double[] exit = exitColumns;
        return exit != null && exit[0] * (x + 0.5) + exit[1] * (z + 0.5) + exit[2] < 0.0;
    }

    private void run(Minecraft minecraft, ClientLevel level, Vec3 eye, FogParams fog, Runnable pass) {
        if (!failed) {
            run(minecraft, level, eye, fog, pass, e -> {
                // Such as another mod's sky that cannot cope with a second world; the plain gradient stays.
                failed = true;
                LOGGER.error("Drawing the sky of {} through a portal failed; it stays plain", level.dimension().location(), e);
            });
        }
    }

    private static void run(Minecraft minecraft, ClientLevel level, Vec3 eye, FogParams fog, Runnable pass,
                            java.util.function.Consumer<RuntimeException> onFailure) {
        LevelRendererAccessor renderer = (LevelRendererAccessor) minecraft.levelRenderer;
        ClientLevel previous = renderer.aetherion$getLevel();
        saved.captureVanilla();
        fog.applyToVanilla();
        // Both passes bring their view in a pose stack; the global one must not add the player's.
        RenderSystem.getModelViewStack().pushMatrix().identity();
        RenderSystem.applyModelViewMatrix();
        RenderSystem.enableCull();
        position = eye;
        fogColor = fog.color;
        renderer.aetherion$setLevel(level);
        try (ContextScope ignored = ContextScope.enter(level)) {
            pass.run();
        } catch (RuntimeException e) {
            onFailure.accept(e);
        } finally {
            renderer.aetherion$setLevel(previous);
            position = null;
            fogColor = null;
            RenderSystem.getModelViewStack().popMatrix();
            RenderSystem.applyModelViewMatrix();
            saved.applyToVanilla();
            RenderSystem.setShaderColor(1.0F, 1.0F, 1.0F, 1.0F);
            RenderSystem.depthMask(true);
            RenderSystem.disableBlend();
            RenderSystem.defaultBlendFunc();
        }
    }

    /** Exchanges the renderer's cloud mesh with this world's, both ways, so neither is rebuilt every frame. */
    private void swapClouds(LevelRendererAccessor r) {
        VertexBuffer buffer = r.aetherion$getCloudBuffer();
        r.aetherion$setCloudBuffer(cloudBuffer);
        cloudBuffer = buffer;
        boolean generate = r.aetherion$getGenerateClouds();
        r.aetherion$setGenerateClouds(generateClouds);
        generateClouds = generate;
        int x = r.aetherion$getPrevCloudX();
        r.aetherion$setPrevCloudX(cloudX);
        cloudX = x;
        int y = r.aetherion$getPrevCloudY();
        r.aetherion$setPrevCloudY(cloudY);
        cloudY = y;
        int z = r.aetherion$getPrevCloudZ();
        r.aetherion$setPrevCloudZ(cloudZ);
        cloudZ = z;
        Vec3 color = r.aetherion$getPrevCloudColor();
        r.aetherion$setPrevCloudColor(cloudColor);
        cloudColor = color;
        CloudStatus type = r.aetherion$getPrevCloudsType();
        r.aetherion$setPrevCloudsType(cloudsType);
        cloudsType = type;
    }

    @Override
    public void close() {
        if (cloudBuffer != null) {
            cloudBuffer.close();
            cloudBuffer = null;
        }
        generateClouds = true;
    }
}
