package com.NiceMan9018.AetherionCore.aetherion_core.shader.uniform;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.BiConsumer;
import javax.annotation.Nullable;
import org.joml.Matrix4f;
import org.joml.Vector2f;
import org.joml.Vector3d;
import org.joml.Vector3f;
import org.joml.Vector4f;

/**
 * The pack format's built-in uniforms, by name (Phase 4b.4): each reads a {@link UniformValues}.
 * The same table serves GLSL uniforms and names inside custom-uniform expressions. Geometry-pass
 * uniforms ({@code entityId}, {@code blockEntityId}, {@code renderStage}, {@code atlasSize}, ...)
 * come with geometry routing in 4b.5.
 */
public final class BuiltinUniforms {
    /** Value sizes: 1 scalar, 2–4 vector, 16 mat4. */
    public record Builtin(int size, boolean integer, BiConsumer<UniformValues, double[]> read) {
        public double[] read(UniformValues values) {
            return readInto(values, new double[size]);
        }

        /** Reads into {@code out} (length {@link #size}) and returns it: no allocation per draw (5.3). */
        public double[] readInto(UniformValues values, double[] out) {
            read.accept(values, out);
            return out;
        }
    }

    private static final Map<String, Builtin> TABLE = new LinkedHashMap<>();

    static {
        // frame
        f("viewWidth", v -> v.viewWidth);
        // per draw (4b.5)
        i("renderStage", v -> v.renderStage);
        put("atlasSize", 2, true, (v, o) -> {
            o[0] = v.atlasWidth;
            o[1] = v.atlasHeight;
        });
        f("alphaTestRef", v -> v.alphaTestRef);
        i("entityId", v -> v.entityId);
        i("blockEntityId", v -> v.blockEntityId);
        i("currentRenderedItemId", v -> v.currentRenderedItemId);
        put("entityColor", 4, false, (v, o) -> {
            o[0] = v.entityColor[0];
            o[1] = v.entityColor[1];
            o[2] = v.entityColor[2];
            o[3] = v.entityColor[3];
        });
        // GL_SRC_ALPHA, GL_ONE_MINUS_SRC_ALPHA, GL_ONE, GL_ONE_MINUS_SRC_ALPHA: vanilla's usual translucency
        put("blendFunc", 4, true, (v, o) -> {
            o[0] = 0x0302;
            o[1] = 0x0303;
            o[2] = 1;
            o[3] = 0x0303;
        });
        f("viewHeight", v -> v.viewHeight);
        f("aspectRatio", v -> (double) v.viewWidth / v.viewHeight);
        f("near", v -> v.near);
        f("far", v -> v.far);
        i("frameCounter", v -> v.frameCounter);
        f("frameTime", v -> v.frameTime);
        f("frameTimeCounter", v -> v.frameTimeCounter);
        // matrices
        m("gbufferModelView", v -> v.modelView);
        m("gbufferModelViewInverse", v -> v.modelViewInverse);
        m("gbufferProjection", v -> v.projection);
        m("gbufferProjectionInverse", v -> v.projectionInverse);
        m("gbufferPreviousModelView", v -> v.previousModelView);
        m("gbufferPreviousProjection", v -> v.previousProjection);
        m("shadowModelView", v -> v.shadowModelView);
        m("shadowModelViewInverse", v -> v.shadowModelViewInverse);
        m("shadowProjection", v -> v.shadowProjection);
        m("shadowProjectionInverse", v -> v.shadowProjectionInverse);
        // Distant Horizons (IP.6)
        m("dhProjection", v -> v.dhProjection);
        m("dhProjectionInverse", v -> v.dhProjectionInverse);
        m("dhPreviousProjection", v -> v.dhPreviousProjection);
        f("dhNearPlane", v -> v.dhNear);
        f("dhFarPlane", v -> v.dhFar);
        i("dhRenderDistance", v -> v.dhRenderDistance);
        // camera
        v3d("cameraPosition", v -> v.cameraPosition);
        v3d("previousCameraPosition", v -> v.previousCameraPosition);
        put("cameraPositionInt", 3, true, (v, o) -> intPart(v.cameraPosition, o));
        put("cameraPositionFract", 3, false, (v, o) -> fractPart(v.cameraPosition, o));
        put("previousCameraPositionInt", 3, true, (v, o) -> intPart(v.previousCameraPosition, o));
        put("previousCameraPositionFract", 3, false, (v, o) -> fractPart(v.previousCameraPosition, o));
        v3d("eyePosition", v -> v.eyePosition);
        put("relativeEyePosition", 3, false, (v, o) -> {
            o[0] = v.eyePosition.x - v.cameraPosition.x;
            o[1] = v.eyePosition.y - v.cameraPosition.y;
            o[2] = v.eyePosition.z - v.cameraPosition.z;
        });
        f("eyeAltitude", v -> v.cameraPosition.y);
        v3("playerLookVector", v -> v.playerLookVector);
        v3("playerBodyVector", v -> v.playerBodyVector);
        // sky
        f("sunAngle", v -> v.sunAngle);
        f("shadowAngle", v -> v.shadowAngle);
        v3("sunPosition", v -> v.sunPosition);
        v3("moonPosition", v -> v.moonPosition);
        v3("shadowLightPosition", v -> v.shadowLightPosition);
        v3("upPosition", v -> v.upPosition);
        // world
        i("worldTime", v -> Math.floorMod(v.dayTime, 24000L));
        i("worldDay", v -> Math.floorDiv(v.dayTime, 24000L));
        i("moonPhase", v -> v.moonPhase);
        f("rainStrength", v -> v.rainStrength);
        f("thunderStrength", v -> v.thunderStrength);
        f("wetness", v -> v.wetness);
        v3("skyColor", v -> v.skyColor);
        put("fogColor", 3, false, (v, o) -> {
            o[0] = v.fogColor.x;
            o[1] = v.fogColor.y;
            o[2] = v.fogColor.z;
        });
        f("fogStart", v -> v.fogStart);
        f("fogEnd", v -> v.fogEnd);
        f("fogDensity", v -> v.fogDensity);
        i("fogMode", v -> 0x2601); // GL_LINEAR: modern fog is always linear
        i("fogShape", v -> v.fogShape);
        f("cloudHeight", v -> v.cloudHeight);
        v4("lightningBoltPosition", v -> v.lightningBoltPosition);
        i("biome", v -> v.biome);
        i("biome_precipitation", v -> v.biomePrecipitation);
        i("biome_category", v -> v.biomeCategory);
        f("temperature", v -> v.temperature);
        f("rainfall", v -> v.rainfall);
        f("endFlashIntensity", v -> 0.0); // 1.21.9+; not in 1.21.1
        // viewer
        i("isEyeInWater", v -> v.isEyeInWater);
        put("eyeBrightness", 2, true, (v, o) -> v2(v.eyeBrightness, o));
        put("eyeBrightnessSmooth", 2, true, (v, o) -> v2(v.eyeBrightnessSmooth, o));
        f("blindness", v -> v.blindness);
        f("darknessFactor", v -> v.darknessFactor);
        f("darknessLightFactor", v -> v.darknessLightFactor);
        f("nightVision", v -> v.nightVision);
        f("screenBrightness", v -> v.screenBrightness);
        i("hideGUI", v -> v.hideGui ? 1 : 0);
        f("playerMood", v -> v.playerMood);
        i("heldItemId", v -> v.heldItemId);
        i("heldItemId2", v -> v.heldItemId2);
        i("heldBlockLightValue", v -> v.heldBlockLightValue);
        i("heldBlockLightValue2", v -> v.heldBlockLightValue2);
        f("currentPlayerHealth", v -> v.currentPlayerHealth);
        f("maxPlayerHealth", v -> v.maxPlayerHealth);
        f("currentPlayerHunger", v -> v.currentPlayerHunger);
        f("maxPlayerHunger", v -> v.maxPlayerHunger);
        f("currentPlayerAir", v -> v.currentPlayerAir);
        f("maxPlayerAir", v -> v.maxPlayerAir);
        b("is_alive", v -> v.isAlive);
        b("is_hurt", v -> v.isHurt);
        b("is_invisible", v -> v.isInvisible);
        b("is_burning", v -> v.isBurning);
        b("is_on_ground", v -> v.isOnGround);
        b("is_sneaking", v -> v.isSneaking);
        b("isElytraFlying", v -> v.isElytraFlying);
        b("heavyFog", v -> v.heavyFog);
        // Distance the camera moved since the last frame, in blocks (what Iris gives packs).
        f("velocity", v -> v.cameraPosition.distance(v.previousCameraPosition));
        b("is_sprinting", v -> v.isSprinting);
        f("centerDepthSmooth", v -> v.centerDepthSmooth);
        // gl_Fog replacement from GlslPatcher
        put("aetherion_Fog.color", 4, false, (v, o) -> {
            o[0] = v.fogColor.x;
            o[1] = v.fogColor.y;
            o[2] = v.fogColor.z;
            o[3] = v.fogColor.w;
        });
        i("aetherion_dimensionId", v -> v.dimensionId);
        b("aetherion_hasSkyLight", v -> v.hasSkyLight);
        f("aetherion_Fog.density", v -> v.fogDensity);
        f("aetherion_Fog.start", v -> v.fogStart);
        f("aetherion_Fog.end", v -> v.fogEnd);
        f("aetherion_Fog.scale", v -> 1.0 / Math.max(1.0e-6, v.fogEnd - v.fogStart));
    }

    private BuiltinUniforms() {
    }

    @Nullable
    public static Builtin get(String name) {
        return TABLE.get(name);
    }

    /**
     * Phase 4b.6b pack contract ({@code AETHERION} ≥ 2): arrays indexed by the dimension flag value,
     * 0 = the player's world, 1–7 = the world seen through the portal with that stencil bit (the
     * player's world's values where no such portal is drawn). Each element is the plain built-in of
     * that world.
     */
    private static final Map<String, String> WORLD_ARRAYS = Map.ofEntries(
            Map.entry("aetherion_worldDimension", "aetherion_dimensionId"),
            Map.entry("aetherion_worldHasSkyLight", "aetherion_hasSkyLight"),
            Map.entry("aetherion_worldCameraPosition", "cameraPosition"),
            Map.entry("aetherion_worldModelView", "gbufferModelView"),
            Map.entry("aetherion_worldModelViewInverse", "gbufferModelViewInverse"),
            Map.entry("aetherion_worldSunPosition", "sunPosition"),
            Map.entry("aetherion_worldShadowLightPosition", "shadowLightPosition"),
            Map.entry("aetherion_worldUpPosition", "upPosition"),
            Map.entry("aetherion_worldSunAngle", "sunAngle"),
            Map.entry("aetherion_worldTime", "worldTime"),
            Map.entry("aetherion_worldRainStrength", "rainStrength"),
            Map.entry("aetherion_worldSkyColor", "skyColor"),
            Map.entry("aetherion_worldFogColor", "fogColor"),
            Map.entry("aetherion_worldFogStart", "fogStart"),
            Map.entry("aetherion_worldFogEnd", "fogEnd"));

    /** Element {@code index} of a world array uniform ({@code name} without "[0]"), or null if it is none. */
    @Nullable
    public static Builtin worldElement(String name, int index) {
        String base = WORLD_ARRAYS.get(name);
        Builtin builtin = base == null ? null : TABLE.get(base);
        if (builtin == null) {
            return null;
        }
        return new Builtin(builtin.size(), builtin.integer(), (v, o) -> builtin.read().accept(v.world(index), o));
    }

    public static boolean isWorldArray(String name) {
        return WORLD_ARRAYS.containsKey(name);
    }

    public static Map<String, Builtin> all() {
        return Collections.unmodifiableMap(TABLE);
    }

    // ---- table helpers -------------------------------------------------------------------------

    private interface D {
        double get(UniformValues v);
    }

    private static void put(String name, int size, boolean integer, BiConsumer<UniformValues, double[]> read) {
        TABLE.put(name, new Builtin(size, integer, read));
    }

    private static void f(String name, D d) {
        put(name, 1, false, (v, o) -> o[0] = d.get(v));
    }

    private static void i(String name, D d) {
        put(name, 1, true, (v, o) -> o[0] = d.get(v));
    }

    private static void b(String name, java.util.function.Predicate<UniformValues> p) {
        put(name, 1, true, (v, o) -> o[0] = p.test(v) ? 1 : 0);
    }

    private static void m(String name, java.util.function.Function<UniformValues, Matrix4f> get) {
        put(name, 16, false, (v, o) -> {
            Matrix4f m = get.apply(v);
            for (int c = 0; c < 4; c++) {
                for (int r = 0; r < 4; r++) {
                    o[c * 4 + r] = m.get(c, r);
                }
            }
        });
    }

    private static void v3(String name, java.util.function.Function<UniformValues, Vector3f> get) {
        put(name, 3, false, (v, o) -> {
            Vector3f x = get.apply(v);
            o[0] = x.x;
            o[1] = x.y;
            o[2] = x.z;
        });
    }

    private static void v3d(String name, java.util.function.Function<UniformValues, Vector3d> get) {
        put(name, 3, false, (v, o) -> {
            Vector3d x = get.apply(v);
            o[0] = x.x;
            o[1] = x.y;
            o[2] = x.z;
        });
    }

    private static void v4(String name, java.util.function.Function<UniformValues, Vector4f> get) {
        put(name, 4, false, (v, o) -> {
            Vector4f x = get.apply(v);
            o[0] = x.x;
            o[1] = x.y;
            o[2] = x.z;
            o[3] = x.w;
        });
    }

    private static void v2(Vector2f x, double[] o) {
        o[0] = Math.round(x.x);
        o[1] = Math.round(x.y);
    }

    private static void intPart(Vector3d p, double[] o) {
        o[0] = Math.floor(p.x);
        o[1] = Math.floor(p.y);
        o[2] = Math.floor(p.z);
    }

    private static void fractPart(Vector3d p, double[] o) {
        o[0] = p.x - Math.floor(p.x);
        o[1] = p.y - Math.floor(p.y);
        o[2] = p.z - Math.floor(p.z);
    }
}
