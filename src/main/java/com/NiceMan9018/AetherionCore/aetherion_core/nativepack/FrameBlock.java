package com.NiceMan9018.AetherionCore.aetherion_core.nativepack;

import com.NiceMan9018.AetherionCore.aetherion_core.shader.uniform.UniformValues;
import java.util.List;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.joml.Vector4f;
import org.lwjgl.opengl.GL15C;
import org.lwjgl.opengl.GL30C;
import org.lwjgl.opengl.GL31C;
import org.lwjgl.system.MemoryUtil;

/**
 * Everything a shader may want to know about the frame, in one uniform block that every program sees as
 * {@code frame}: written once, bound once. The GLSL declaration and the offsets come from the same list, so they
 * cannot disagree. Directions are unit vectors in world axes; positions are relative to the camera.
 */
final class FrameBlock implements AutoCloseable {
    static final int BINDING = 24;
    /** The block's name in GLSL, by which {@link GlProgram} ties it to {@link #BINDING}. */
    static final String NAME = "AetherionFrame";

    private static final StringBuilder MEMBERS = new StringBuilder();
    private static int next;

    private static final int VIEW = matrix("view");
    private static final int VIEW_INVERSE = matrix("viewInverse");
    private static final int PROJECTION = matrix("projection");
    private static final int PROJECTION_INVERSE = matrix("projectionInverse");
    private static final int VIEW_PROJECTION = matrix("viewProjection");
    private static final int VIEW_PROJECTION_INVERSE = matrix("viewProjectionInverse");
    /** For positions relative to this frame's camera; without {@link #JITTER}. */
    private static final int PREVIOUS_VIEW_PROJECTION = matrix("previousViewProjection");
    /** From positions relative to the camera to texture coordinates and depth in each cascade. */
    private static final int SHADOW_MATRICES = matrices("shadowMatrix", PackManifest.MAX_CASCADES);
    /** x: size of a texel in blocks, y: depth range in blocks, z: radius in blocks, w: 1 if the cascade is there. */
    private static final int SHADOW_INFO = vec4s("shadowInfo", PackManifest.MAX_CASCADES);
    /** The camera's block, wrapped at 65536 blocks, and the position within it. */
    private static final int CAMERA_BLOCK = add("ivec3", "cameraBlock", 12, 16);
    private static final int FRAME_INDEX = add("int", "index", 4, 4);
    private static final int CAMERA_FRACTION = vec3("cameraFraction");
    /** Seconds, wrapped after an hour. */
    private static final int TIME = scalar("time");
    /** From last frame's camera to this one's. */
    private static final int CAMERA_MOVEMENT = vec3("cameraMovement");
    private static final int DELTA_TIME = scalar("deltaTime");
    private static final int RESOLUTION = vec2("resolution");
    private static final int PIXEL_SIZE = vec2("pixelSize");
    private static final int SUN_DIRECTION = vec3("sunDirection");
    /** 0..1 over a day; 0 is sunrise, 0.25 noon, 0.5 sunset. */
    private static final int DAY_FRACTION = scalar("dayFraction");
    private static final int MOON_DIRECTION = vec3("moonDirection");
    /** 1 at full moon, 0 at new moon. */
    private static final int MOON_BRIGHTNESS = scalar("moonBrightness");
    /** Sun, moon and stars turn around this. */
    private static final int SKY_AXIS = vec3("skyAxis");
    /** 0 full, 4 new, up to 7 waxing again. */
    private static final int MOON_PHASE = scalar("moonPhase");
    /** Towards the sun or the moon, whichever casts shadows. */
    private static final int LIGHT_DIRECTION = vec3("lightDirection");
    /** 1 while the sun is that light, 0 for the moon. */
    private static final int SUN_IS_LIGHT = scalar("sunIsLight");
    /** What the game itself would show there, in sRGB. */
    private static final int SKY_COLOR = vec3("skyColor");
    private static final int RAIN = scalar("rain");
    private static final int FOG_COLOR = vec3("fogColor");
    private static final int THUNDER = scalar("thunder");
    private static final int FOG_START = scalar("fogStart");
    private static final int FOG_END = scalar("fogEnd");
    /** Blocks to the edge of the loaded world. */
    private static final int VIEW_DISTANCE = scalar("viewDistance");
    private static final int NEAR_PLANE = scalar("nearPlane");
    /** Block and sky light at the eye, 0..1, following slowly. */
    private static final int EYE_LIGHT = vec2("eyeLight");
    /** 0 air, 1 water, 2 lava, 3 powder snow. */
    private static final int EYE_MEDIUM = add("int", "eyeMedium", 4, 4);
    /** 0 Overworld, 1 Nether, 2 End, 3 other. */
    private static final int DIMENSION = add("int", "dimension", 4, 4);
    private static final int NIGHT_VISION = scalar("nightVision");
    private static final int BLINDNESS = scalar("blindness");
    private static final int DARKNESS = scalar("darkness");
    /** Follows rain with a delay: puddles dry slowly. */
    private static final int WETNESS = scalar("wetness");
    /** Light of what the player holds, 0..1. */
    private static final int HELD_LIGHT = scalar("heldLight");
    private static final int HAS_SKY = scalar("hasSky");
    private static final int CLOUD_HEIGHT = scalar("cloudHeight");
    /** The player's brightness setting, 0..1. */
    private static final int BRIGHTNESS = scalar("brightness");
    /** How far this frame's picture is shifted, less than a pixel, in clip space; part of the projection matrices above. */
    private static final int JITTER = vec2("jitter");
    /** 0 when last frame's pictures show something else: the first frame, another size, another world. */
    private static final int HAS_PREVIOUS = scalar("hasPrevious");
    /** How many of {@link #PORTAL_PLANES} there are. */
    private static final int PORTALS = add("int", "portals", 4, 4);
    /** The plane behind which this world is seen, xyz into it: the portal's far end; 0, 0, 0, 1 for the player's world. */
    private static final int ENTRY = add("vec4", "entry", 16, 16);
    /** The surfaces in this world that others are seen through. */
    private static final int PORTAL_PLANES = vec4s("portalPlane", WorldView.MAX_PORTALS);

    /** How many places there are where this world and another meet: {@link Opening}. */
    private static final int OPENINGS = add("int", "openings", 4, 4);
    /** xyz relative to the camera, w: half its width. */
    private static final int OPENING_CENTER = vec4s("openingCenter", WorldView.MAX_PORTALS);
    /** w: half its height. */
    private static final int OPENING_RIGHT = vec4s("openingRight", WorldView.MAX_PORTALS);
    /** w: 0..1, how much light goes through. */
    private static final int OPENING_UP = vec4s("openingUp", WorldView.MAX_PORTALS);
    /** rgb: the colour it shines in, in sRGB, 0 for none; w: where its open part ends, in half widths and heights: 0 nothing, 1.41 all. */
    private static final int OPENING_GLOW = vec4s("openingGlow", WorldView.MAX_PORTALS);
    /** Of this world and the one beyond in turn; x: height of the sun, y: moon brightness, z: rain, w: 1 with a sky. */
    private static final int SIDE_SKY = vec4s("sideSky", 2 * WorldView.MAX_PORTALS);
    /** xyz: fog colour of the biome in sRGB, w: as dimension. */
    private static final int SIDE_FOG = vec4s("sideFog", 2 * WorldView.MAX_PORTALS);
    /** x: light from blocks, y: from the sky, 0..1. */
    private static final int SIDE_LIGHT = vec4s("sideLight", 2 * WorldView.MAX_PORTALS);

    private static final int BYTES = next + 15 & ~15;

    private static int matrix(String name) {
        return add("mat4", name, 64, 16);
    }

    private static int matrices(String name, int count) {
        return add("mat4", name + "[" + count + "]", 64 * count, 16);
    }

    private static int vec4s(String name, int count) {
        return add("vec4", name + "[" + count + "]", 16 * count, 16);
    }

    private static int vec3(String name) {
        return add("vec3", name, 12, 16);
    }

    private static int vec2(String name) {
        return add("vec2", name, 8, 8);
    }

    private static int scalar(String name) {
        return add("float", name, 4, 4);
    }

    /** std140: a member starts at a multiple of its alignment; a number may follow a vec3 in its last four bytes. */
    private static int add(String type, String declaration, int bytes, int alignment) {
        int offset = next + alignment - 1 & -alignment;
        next = offset + bytes;
        MEMBERS.append("    ").append(type).append(' ').append(declaration).append(";\n");
        return offset;
    }

    static String glsl() {
        return "layout(std140) uniform " + NAME + " {\n" + MEMBERS + "} frame;\n";
    }

    static int bytes() {
        return BYTES;
    }

    private final long data = MemoryUtil.nmemCalloc(1, BYTES);
    private final int buffer = GL15C.glGenBuffers();
    private final Matrix4f scratch = new Matrix4f();

    /** @param jitterX in pixels, -0.5 to 0.5 */
    void fill(UniformValues v, int width, int height, float jitterX, float jitterY, boolean hasPrevious) {
        float shiftX = 2.0F * jitterX / width;
        float shiftY = 2.0F * jitterY / height;
        put(JITTER, shiftX, shiftY);
        put(HAS_PREVIOUS, hasPrevious ? 1.0F : 0.0F);
        put(VIEW, v.modelView);
        put(VIEW_INVERSE, v.modelViewInverse);
        put(PROJECTION, scratch.translation(shiftX, shiftY, 0.0F).mul(v.projection)); // clip space: x moves with w
        put(PROJECTION_INVERSE, scratch.invert());
        put(VIEW_PROJECTION, scratch.translation(shiftX, shiftY, 0.0F).mul(v.projection).mul(v.modelView));
        put(VIEW_PROJECTION_INVERSE, scratch.invert());
        float mx = (float) (v.cameraPosition.x - v.previousCameraPosition.x);
        float my = (float) (v.cameraPosition.y - v.previousCameraPosition.y);
        float mz = (float) (v.cameraPosition.z - v.previousCameraPosition.z);
        put(PREVIOUS_VIEW_PROJECTION, v.previousProjection.mul(v.previousModelView, scratch).translate(mx, my, mz));

        double x = Math.floor(v.cameraPosition.x);
        double y = Math.floor(v.cameraPosition.y);
        double z = Math.floor(v.cameraPosition.z);
        putInt(CAMERA_BLOCK, (int) x & 0xFFFF);
        putInt(CAMERA_BLOCK + 4, (int) y);
        putInt(CAMERA_BLOCK + 8, (int) z & 0xFFFF);
        put(FRAME_INDEX, v.frameCounter);
        put(CAMERA_FRACTION, (float) (v.cameraPosition.x - x), (float) (v.cameraPosition.y - y), (float) (v.cameraPosition.z - z));
        put(TIME, v.frameTimeCounter);
        put(CAMERA_MOVEMENT, mx, my, mz);
        put(DELTA_TIME, v.frameTime);
        put(RESOLUTION, width, height);
        put(PIXEL_SIZE, 1.0F / width, 1.0F / height);

        Vector3f sun = sunDirection(v.celestialAngle, v.sunPathRotation);
        boolean day = v.sunAngle <= 0.5F;
        put(SUN_DIRECTION, sun.x, sun.y, sun.z);
        put(DAY_FRACTION, v.sunAngle);
        put(MOON_DIRECTION, -sun.x, -sun.y, -sun.z);
        put(MOON_BRIGHTNESS, Math.abs(v.moonPhase - 4) / 4.0F);
        Vector3f axis = skyAxis(v.sunPathRotation);
        put(SKY_AXIS, axis.x, axis.y, axis.z);
        put(MOON_PHASE, (float) v.moonPhase);
        float side = day ? 1.0F : -1.0F;
        put(LIGHT_DIRECTION, side * sun.x, side * sun.y, side * sun.z);
        put(SUN_IS_LIGHT, day ? 1.0F : 0.0F);
        put(SKY_COLOR, v.skyColor.x, v.skyColor.y, v.skyColor.z);
        put(RAIN, v.rainStrength);
        put(FOG_COLOR, v.fogColor.x, v.fogColor.y, v.fogColor.z);
        put(THUNDER, v.thunderStrength);
        put(FOG_START, v.fogStart);
        put(FOG_END, v.fogEnd);
        put(VIEW_DISTANCE, v.far);
        put(NEAR_PLANE, v.near);
        put(EYE_LIGHT, v.eyeBrightnessSmooth.x / 240.0F, v.eyeBrightnessSmooth.y / 240.0F);
        putInt(EYE_MEDIUM, v.isEyeInWater);
        putInt(DIMENSION, switch (v.dimensionId) {
            case 0 -> 0;
            case -1 -> 1;
            case 1 -> 2;
            default -> 3;
        });
        put(NIGHT_VISION, v.nightVision);
        put(BLINDNESS, v.blindness);
        put(DARKNESS, v.darknessFactor);
        put(WETNESS, v.wetness);
        put(HELD_LIGHT, Math.max(v.heldBlockLightValue, v.heldBlockLightValue2) / 15.0F);
        put(HAS_SKY, v.hasSkyLight ? 1.0F : 0.0F);
        put(CLOUD_HEIGHT, Float.isNaN(v.cloudHeight) ? -1.0E6F : (float) (v.cloudHeight - v.cameraPosition.y));
        put(BRIGHTNESS, v.screenBrightness);
    }

    /** Planes relative to the camera. */
    void portals(Vector4f entry, List<Vector4f> planes) {
        entry.getToAddress(data + ENTRY);
        putInt(PORTALS, planes.size());
        for (int i = 0; i < planes.size(); i++) {
            planes.get(i).getToAddress(data + PORTAL_PLANES + 16L * i);
        }
    }

    void openings(List<Opening> openings) {
        putInt(OPENINGS, openings.size());
        for (int i = 0; i < openings.size(); i++) {
            Opening o = openings.get(i);
            put(OPENING_CENTER + 16 * i, o.center(), (float) o.width() * 0.5F);
            put(OPENING_RIGHT + 16 * i, o.right(), (float) o.height() * 0.5F);
            put(OPENING_UP + 16 * i, o.up(), o.strength());
            put(OPENING_GLOW + 16 * i, (o.glow() >> 16 & 255) / 255.0F, (o.glow() >> 8 & 255) / 255.0F, (o.glow() & 255) / 255.0F);
            put(OPENING_GLOW + 16 * i + 12, o.edge());
            side(2 * i, o.here());
            side(2 * i + 1, o.there());
        }
    }

    private void side(int index, Opening.Side side) {
        int at = 16 * index;
        put(SIDE_SKY + at, side.sun(), side.moon(), side.rain());
        put(SIDE_SKY + at + 12, side.hasSky() ? 1.0F : 0.0F);
        put(SIDE_FOG + at, (side.fog() >> 16 & 255) / 255.0F, (side.fog() >> 8 & 255) / 255.0F, (side.fog() & 255) / 255.0F);
        put(SIDE_FOG + at + 12, (float) side.dimension());
        put(SIDE_LIGHT + at, side.block(), side.sky());
    }

    private void put(int offset, net.minecraft.world.phys.Vec3 xyz, float w) {
        put(offset, (float) xyz.x, (float) xyz.y, (float) xyz.z);
        put(offset + 12, w);
    }

    /** What sun, moon and stars turn around. */
    static Vector3f skyAxis(float tiltDegrees) {
        double tilt = Math.toRadians(tiltDegrees);
        return new Vector3f(0.0F, (float) Math.sin(tilt), (float) Math.cos(tilt));
    }

    /** Vanilla's sky: the sun starts at +Y, turned by the time of day and the pack's tilt. */
    static Vector3f sunDirection(float celestialAngle, float tiltDegrees) {
        return new Matrix4f().rotateY((float) Math.toRadians(-90.0)).rotateZ((float) Math.toRadians(tiltDegrees))
                .rotateX((float) (celestialAngle * Math.PI * 2.0)).transformDirection(new Vector3f(0, 1, 0)).normalize();
    }

    /** Fog as the game set it up for this frame, known only once the terrain has begun. */
    void fog(UniformValues v) {
        put(FOG_COLOR, v.fogColor.x, v.fogColor.y, v.fogColor.z);
        put(FOG_START, v.fogStart);
        put(FOG_END, v.fogEnd);
    }

    void cascade(int index, Matrix4f toTexture, float texelBlocks, float depthBlocks, float radius) {
        toTexture.getToAddress(data + SHADOW_MATRICES + 64L * index);
        long info = data + SHADOW_INFO + 16L * index;
        MemoryUtil.memPutFloat(info, texelBlocks);
        MemoryUtil.memPutFloat(info + 4, depthBlocks);
        MemoryUtil.memPutFloat(info + 8, radius);
        MemoryUtil.memPutFloat(info + 12, 1.0F);
    }

    void noCascades() {
        MemoryUtil.memSet(data + SHADOW_INFO, 0, 16L * PackManifest.MAX_CASCADES);
    }

    /** Its values are the ones shaders see from now on. */
    void bind() {
        GL30C.glBindBufferBase(GL31C.GL_UNIFORM_BUFFER, BINDING, buffer);
    }

    void upload() {
        bind();
        GL15C.nglBufferData(GL31C.GL_UNIFORM_BUFFER, BYTES, data, GL15C.GL_STREAM_DRAW); // a new storage: earlier draws keep the old values
    }

    private void put(int offset, Matrix4f matrix) {
        matrix.getToAddress(data + offset);
    }

    private void put(int offset, float value) {
        MemoryUtil.memPutFloat(data + offset, value);
    }

    private void put(int offset, float x, float y) {
        put(offset, x);
        put(offset + 4, y);
    }

    private void put(int offset, float x, float y, float z) {
        put(offset, x, y);
        put(offset + 8, z);
    }

    private void put(int offset, int value) {
        putInt(offset, value);
    }

    private void putInt(int offset, int value) {
        MemoryUtil.memPutInt(data + offset, value);
    }

    @Override
    public void close() {
        GL15C.glDeleteBuffers(buffer);
        MemoryUtil.nmemFree(data);
    }
}
