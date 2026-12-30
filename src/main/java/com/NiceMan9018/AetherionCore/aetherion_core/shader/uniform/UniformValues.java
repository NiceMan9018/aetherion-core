package com.NiceMan9018.AetherionCore.aetherion_core.shader.uniform;

import org.joml.Matrix4f;
import org.joml.Vector2f;
import org.joml.Vector3d;
import org.joml.Vector3f;
import org.joml.Vector4f;

/**
 * Everything a pack's built-in uniforms read, for one world context (Phase 4b.4). One instance per
 * context, refilled each frame: the player's world now, each portal world in 4b.6 (decision D6).
 * {@code UniformCapture} fills it from Minecraft; the derived values (sun and shadow matrices,
 * smoothed values) are computed here without Minecraft, so they are unit-testable.
 * Render thread only.
 */
public final class UniformValues {
    // ---- frame ----
    public int viewWidth = 1;
    public int viewHeight = 1;
    // ---- per draw (geometry passes, 4b.5) ----
    /** {@code MC_RENDER_STAGE_*} of the draw. */
    public int renderStage;
    /** Size of the draw's texture (the block atlas for terrain). */
    public int atlasWidth;
    public int atlasHeight;
    /** Entity / block entity / item being drawn (entity/block/item.properties ids, 4b.5c); -1 = none. */
    public int entityId;
    public int blockEntityId;
    public int currentRenderedItemId;
    /** The drawing program's {@code alphaTest.*} reference (0.1 unless the pack says otherwise). */
    public float alphaTestRef = 0.1F;
    /** Overlay tint of the entity being drawn (red while hurt), rgba; alpha 0 = none. */
    public final float[] entityColor = new float[4];
    public float near = 0.05F;
    public float far;
    public int frameCounter;
    public float frameTime;
    public float frameTimeCounter;

    // ---- camera ----
    public final Matrix4f modelView = new Matrix4f();
    public final Matrix4f modelViewInverse = new Matrix4f();
    public final Matrix4f projection = new Matrix4f();
    public final Matrix4f projectionInverse = new Matrix4f();
    public final Matrix4f previousModelView = new Matrix4f();
    public final Matrix4f previousProjection = new Matrix4f();
    public final Vector3d cameraPosition = new Vector3d();
    public final Vector3d previousCameraPosition = new Vector3d();
    public final Vector3d eyePosition = new Vector3d();
    public final Vector3f playerLookVector = new Vector3f(0, 0, 1);
    public final Vector3f playerBodyVector = new Vector3f(0, 0, 1);

    // ---- Distant Horizons (IP.6) ----
    /** Without DH: the planes 0.01, the game's render distance and projection, as Iris gives them. */
    public float dhNear = NO_DH_PLANE;
    public float dhFar = NO_DH_PLANE;
    /** In blocks. */
    public int dhRenderDistance;
    public final Matrix4f dhProjection = new Matrix4f();
    public final Matrix4f dhProjectionInverse = new Matrix4f();
    public final Matrix4f dhPreviousProjection = new Matrix4f();
    private static final float NO_DH_PLANE = 0.01F;

    // ---- sky and shadow (derived in updateCelestial) ----
    /** Vanilla's celestial angle: 0 = noon, 0.25 = sunset. */
    public float celestialAngle;
    public float sunAngle;
    public float shadowAngle;
    public final Vector3f sunPosition = new Vector3f();
    public final Vector3f moonPosition = new Vector3f();
    public final Vector3f shadowLightPosition = new Vector3f();
    public final Vector3f upPosition = new Vector3f();
    public final Matrix4f shadowModelView = new Matrix4f();
    public final Matrix4f shadowModelViewInverse = new Matrix4f();
    public final Matrix4f shadowProjection = new Matrix4f();
    public final Matrix4f shadowProjectionInverse = new Matrix4f();

    // ---- world ----
    public long dayTime;
    public int moonPhase;
    public float rainStrength;
    public float thunderStrength;
    public float wetness;
    public final Vector3f skyColor = new Vector3f();
    public final Vector4f fogColor = new Vector4f(0, 0, 0, 1);
    public float fogStart;
    public float fogEnd = 1.0F;
    public float fogDensity;
    /** 0 = sphere, 1 = cylinder, as vanilla's {@code FogShape}. */
    public int fogShape;
    public float cloudHeight = Float.NaN;
    /** Relative to the camera; w = 1 while a bolt exists. */
    public final Vector4f lightningBoltPosition = new Vector4f();
    public int biome;
    /** Place in {@link CustomUniforms#CATEGORIES}. */
    public int biomeCategory;
    /** 0 none, 1 rain, 2 snow. */
    public int biomePrecipitation;
    public float temperature;
    public float rainfall;

    // ---- viewer ----
    /** 0 air, 1 water, 2 lava, 3 powder snow. */
    public int isEyeInWater;
    /** Block and sky light at the eye, ×16 (0..240). */
    public final Vector2f eyeBrightness = new Vector2f();
    public final Vector2f eyeBrightnessSmooth = new Vector2f();
    public float blindness;
    public float darknessFactor;
    public float darknessLightFactor;
    public float nightVision;
    public float screenBrightness;
    public boolean hideGui;
    public float playerMood;
    public int heldItemId = -1;
    public int heldItemId2 = -1;
    public int heldBlockLightValue;
    public int heldBlockLightValue2;
    public float currentPlayerHealth = -1;
    public float maxPlayerHealth = -1;
    public float currentPlayerHunger = -1;
    public float maxPlayerHunger = -1;
    public float currentPlayerAir = -1;
    public float maxPlayerAir = -1;
    public boolean isAlive = true;
    public boolean isHurt;
    public boolean isInvisible;
    public boolean isBurning;
    public boolean isOnGround;
    public boolean isSneaking;
    public boolean isElytraFlying;
    public boolean heavyFog;
    public boolean isSprinting;
    /** Depth-buffer value at the screen centre (one frame late), and smoothed. */
    public float centerDepth = 1.0F;
    public float centerDepthSmooth = 1.0F;

    // ---- pack constants (from const directives) ----
    public float sunPathRotation;
    public float shadowDistance = 160.0F;
    public float shadowIntervalSize = 2.0F;
    /** IP.4: {@code shadowNearPlane}/{@code shadowFarPlane}, Iris's defaults; -1 is the render distance, DH's when it draws. */
    public float shadowNearPlane = -100.05F;
    public float shadowFarPlane = 156.0F;
    public float eyeBrightnessHalflife = 10.0F;
    public float centerDepthHalflife = 1.0F;
    public float wetnessHalflife = 600.0F;
    public float drynessHalflife = 200.0F;

    // ---- worlds on screen (Phase 4b.6b) ----
    /** -1 Nether, 0 Overworld, 1 End, 2 any other dimension (from {@code captureWorld}). */
    public int dimensionId;
    public boolean hasSkyLight = true;
    /** Number of worlds the dimension flag can name: 0 = the player's world, 1–7 = portal stencil bits. */
    public static final int MAX_WORLDS = 8;
    /**
     * The player's world's values only: the values of each world on screen by flag value, for the
     * {@code aetherion_world*[8]} uniforms of full-screen passes. Null entries mean this world.
     */
    public final UniformValues[] worlds = new UniformValues[MAX_WORLDS];

    /** The values of the world with flag value {@code index}; this world where there is none. */
    public UniformValues world(int index) {
        UniformValues w = index > 0 && index < MAX_WORLDS ? worlds[index] : null;
        return w != null ? w : this;
    }

    /** The pack constants of {@code from} (a portal world's values follow the player's world's). */
    public static void copyConstants(UniformValues from, UniformValues to) {
        to.sunPathRotation = from.sunPathRotation;
        to.shadowDistance = from.shadowDistance;
        to.shadowIntervalSize = from.shadowIntervalSize;
        to.shadowNearPlane = from.shadowNearPlane;
        to.shadowFarPlane = from.shadowFarPlane;
        to.eyeBrightnessHalflife = from.eyeBrightnessHalflife;
        to.centerDepthHalflife = from.centerDepthHalflife;
        to.wetnessHalflife = from.wetnessHalflife;
        to.drynessHalflife = from.drynessHalflife;
    }

    private long lastNanos;
    private boolean first = true;
    private boolean smoothedStarted;

    /** Self-test: the pack's waves, clouds, dither and TAA jitter stand still between pictures. */
    public static volatile boolean holdClockForTest;

    /** A pipeline was built (pack loaded, dimension entered): the pack's clock starts over, as in Iris. */
    public void restartClock() {
        frameTimeCounter = 0.0F;
        frameCounter = 0;
    }

    /** All worlds on the screen have the same time: this one goes on from where the other is. */
    public void followClock(UniformValues other) {
        frameTimeCounter = other.frameTimeCounter;
        frameCounter = other.frameCounter;
        frameTime = other.frameTime;
        lastNanos = other.lastNanos;
    }

    /** What follows slowly starts at once with what is there: after a jump, or in a world not seen for a while. */
    public void restartSmoothing() {
        smoothedStarted = false;
    }

    /** Start of a frame: matrices, camera, time. */
    public void beginFrame(Matrix4f viewRotation, Matrix4f projectionMatrix, double camX, double camY, double camZ,
                           float farPlane, long nanos) {
        previousModelView.set(first ? viewRotation : modelView);
        previousProjection.set(first ? projectionMatrix : projection);
        previousCameraPosition.set(first ? new Vector3d(camX, camY, camZ) : cameraPosition);
        modelView.set(viewRotation);
        modelView.invert(modelViewInverse);
        projection.set(projectionMatrix);
        projection.invert(projectionInverse);
        cameraPosition.set(camX, camY, camZ);
        far = farPlane;
        frameTime = first ? 0.0F : Math.min((nanos - lastNanos) / 1.0e9F, 1.0F);
        lastNanos = nanos;
        if (!holdClockForTest) {
            frameTimeCounter = (frameTimeCounter + frameTime) % 3600.0F;
            frameCounter = (frameCounter + 1) % 720720;
        }
        boolean start = first;
        first = false;
        dhPreviousProjection.set(dhProjection);
        clearDistantHorizons();
        if (start) {
            dhPreviousProjection.set(dhProjection);
        }
    }

    /** This frame draws no distant terrain. {@link #beginFrame} starts every frame with this. */
    private void clearDistantHorizons() {
        dhNear = NO_DH_PLANE;
        dhFar = NO_DH_PLANE;
        dhRenderDistance = (int) far;
        dhProjection.set(projection);
        dhProjectionInverse.set(projectionInverse);
    }

    /**
     * After {@link #beginFrame}, when DH draws: its distance in blocks and clip planes. Its projection
     * is the game's with those planes, so near and distant terrain line up.
     */
    public void distantHorizons(float near, float far, int distance) {
        dhNear = near;
        dhFar = far;
        dhRenderDistance = distance;
        dhProjection.set(projection).m22((far + near) / (near - far)).m32(2.0F * far * near / (near - far));
        dhProjection.invert(dhProjectionInverse);
    }

    /**
     * Sun, moon, up and shadow matrices from {@link #celestialAngle} and the camera. The sun
     * follows vanilla's sky: rotate Y by -90°, Z by {@code sunPathRotation}, X by the celestial angle,
     * then +Y. The shadow camera sits 100 blocks towards the shadow light, looking at the player;
     * its origin snaps to {@code shadowIntervalSize} in world space so shadows don't crawl.
     */
    public void updateCelestial() {
        float a = celestialAngle;
        sunAngle = a < 0.75F ? a + 0.25F : a - 0.75F;
        boolean day = sunAngle <= 0.5F;
        shadowAngle = day ? sunAngle : sunAngle - 0.5F;

        Matrix4f sky = new Matrix4f().rotateY((float) Math.toRadians(-90.0))
                .rotateZ((float) Math.toRadians(sunPathRotation))
                .rotateX((float) (a * Math.PI * 2.0));
        Vector3f sunWorld = sky.transformDirection(new Vector3f(0, 100, 0));
        modelView.transformDirection(sunWorld, sunPosition);
        moonPosition.set(sunPosition).negate();
        shadowLightPosition.set(day ? sunPosition : moonPosition);
        modelView.transformDirection(new Vector3f(0, 100, 0), upPosition);

        // Light rotation: the sky rotation at the shadow angle (moon = sun half a day later).
        float lightAngle = shadowAngle - 0.25F;
        Matrix4f light = new Matrix4f().rotateY((float) Math.toRadians(-90.0))
                .rotateZ((float) Math.toRadians(sunPathRotation))
                .rotateX((float) (lightAngle * Math.PI * 2.0));
        float interval = shadowIntervalSize;
        float fx = interval > 0 ? (float) floorMod(cameraPosition.x, interval) : 0.0F;
        float fy = interval > 0 ? (float) floorMod(cameraPosition.y, interval) : 0.0F;
        float fz = interval > 0 ? (float) floorMod(cameraPosition.z, interval) : 0.0F;
        shadowModelView.identity().rotateX((float) Math.toRadians(90.0))
                .mul(light.invert()).translate(fx, fy, fz);
        shadowModelView.invert(shadowModelViewInverse);
        shadowProjection.setOrtho(-shadowDistance, shadowDistance, -shadowDistance, shadowDistance,
                shadowNearPlane == -1.0F ? -dhRenderDistance : shadowNearPlane,
                shadowFarPlane == -1.0F ? dhRenderDistance : shadowFarPlane);
        shadowProjection.invert(shadowProjectionInverse);
    }

    /** Smoothed values: eye brightness, wetness, centre depth. Half-lives are in ticks. */
    public void updateSmoothed() {
        if (!smoothedStarted) {
            eyeBrightnessSmooth.set(eyeBrightness);
            wetness = rainStrength;
            centerDepthSmooth = centerDepth;
            smoothedStarted = true;
            return;
        }
        float dt = frameTime;
        eyeBrightnessSmooth.x = halfLife(eyeBrightnessSmooth.x, eyeBrightness.x, dt, eyeBrightnessHalflife);
        eyeBrightnessSmooth.y = halfLife(eyeBrightnessSmooth.y, eyeBrightness.y, dt, eyeBrightnessHalflife);
        wetness = halfLife(wetness, rainStrength, dt, rainStrength > wetness ? wetnessHalflife : drynessHalflife);
        centerDepthSmooth = halfLife(centerDepthSmooth, centerDepth, dt, centerDepthHalflife);
    }

    /** Moves {@code current} towards {@code target}, halving the gap every {@code halfLifeTicks} ticks. */
    public static float halfLife(float current, float target, float dtSeconds, float halfLifeTicks) {
        if (halfLifeTicks <= 0.0F) {
            return target;
        }
        double k = Math.pow(0.5, dtSeconds / (halfLifeTicks / 20.0));
        return (float) (target + (current - target) * k);
    }

    private static double floorMod(double value, double interval) {
        return value - Math.floor(value / interval) * interval;
    }
}
