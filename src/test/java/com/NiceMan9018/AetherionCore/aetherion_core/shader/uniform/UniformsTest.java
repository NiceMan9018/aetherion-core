package com.NiceMan9018.AetherionCore.aetherion_core.shader.uniform;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.LinkedHashMap;
import java.util.Map;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.joml.Vector4f;
import org.junit.jupiter.api.Test;

class UniformsTest {
    private static final UniformExpression.Frame FRAME = () -> 0.05;

    private static double[] eval(String expression) throws UniformExpression.ParseException {
        UniformValues values = new UniformValues();
        values.viewWidth = 1920;
        values.viewHeight = 1080;
        values.frameCounter = 13;
        values.sunPosition.set(0, 60, 80);
        values.modelViewInverse.set(new Matrix4f().rotateY(0.5F));
        values.dayTime = 30000;
        return UniformExpression.parse(expression, name -> {
            BuiltinUniforms.Builtin b = BuiltinUniforms.get(name);
            return b == null ? null : new UniformExpression.Node() {
                public int size() {
                    return b.size();
                }

                public double[] eval(UniformExpression.Frame f) {
                    return b.read(values);
                }
            };
        }).eval(FRAME);
    }

    @Test
    void arithmeticAndPrecedence() throws Exception {
        assertEquals(7.0, eval("1 + 2 * 3")[0]);
        assertEquals(9.0, eval("(1 + 2) * 3")[0]);
        assertEquals(5.0, eval("frameCounter % 8")[0]);
        assertEquals(-2.5, eval("-5.0 / 2")[0]);
        assertEquals(1.0, eval("2 > 1 && !(3 < 1) || false")[0]);
        assertEquals(1.0, eval("1.0e1 == 10")[0]);
        assertEquals(6000.0, eval("worldTime")[0]);
        assertEquals(1.0, eval("worldDay")[0]);
    }

    @Test
    void vectorsComponentsAndMatrices() throws Exception {
        assertArrayEquals(new double[]{1.0 / 1920, 1.0 / 1080}, eval("vec2(1.0 / viewWidth, 1.0 / viewHeight)"));
        assertArrayEquals(new double[]{0, 0.6, 0.8}, eval("sunPosition / 100"), 1e-6);
        assertEquals(80.0, eval("sunPosition.z")[0]);
        assertArrayEquals(new double[]{60, 0}, eval("sunPosition.yx"));
        assertEquals(60.0, eval("sunPosition.g")[0]);
        // gbufferModelViewInverse.2.0 is column 2, row 0: the view direction's x in world space.
        Matrix4f m = new Matrix4f().rotateY(0.5F);
        assertEquals(m.m20(), eval("gbufferModelViewInverse.2.0")[0], 1e-6);
        assertEquals(m.m21(), eval("gbufferModelViewInverse.2.1")[0], 1e-6);
        assertArrayEquals(new double[]{2, 2, 2}, eval("vec3(2)"));
        assertThrows(UniformExpression.ParseException.class, () -> eval("vec3(1, 2)"));
        assertThrows(UniformExpression.ParseException.class, () -> eval("sunPosition.w"));
    }

    @Test
    void functions() throws Exception {
        assertEquals(2.0, eval("if(1 > 2, 1, 3 > 2, 2, 3)")[0]);
        assertEquals(3.0, eval("if(false, 1, 3)")[0]);
        assertEquals(1.0, eval("in(frameCounter, 1, 13, 20)")[0]);
        assertEquals(0.0, eval("in(frameCounter, 1, 2)")[0]);
        assertEquals(1.0, eval("between(5, 0, 10)")[0]);
        assertEquals(1.0, eval("equals(0.3, 0.31, 0.02)")[0]);
        assertEquals(0.5, eval("clamp(0.5, 0, 1)")[0]);
        assertEquals(3.0, eval("max(1, 3, 2)")[0]);
        assertEquals(Math.cos(Math.atan(1.0)), eval("cos(atan(1.0))")[0], 1e-12);
        assertEquals(0.25, eval("frac(2.25)")[0]);
        assertEquals(1.0, eval("fmod(-3, 2)")[0]);
        assertEquals(Math.PI, eval("pi")[0]);
        assertThrows(UniformExpression.ParseException.class, () -> eval("nosuch(1)"));
        assertThrows(UniformExpression.ParseException.class, () -> eval("unknownName + 1"));
    }

    @Test
    void smoothApproachesTarget() throws Exception {
        double[] target = {0};
        UniformExpression.Node node = UniformExpression.parse("smooth(7, x, 1, 0)", name -> name.equals("x")
                ? new UniformExpression.Node() {
                    public int size() {
                        return 1;
                    }

                    public double[] eval(UniformExpression.Frame f) {
                        return target;
                    }
                } : null);
        assertEquals(0.0, node.eval(FRAME)[0]); // starts at the first value
        target[0] = 1;
        double v = 0;
        for (int i = 0; i < 20; i++) { // 20 frames of 0.05 s = the 1 s fade-up time
            v = node.eval(FRAME)[0];
        }
        assertEquals(0.99, v, 1e-6);
        target[0] = 0;
        assertEquals(0.0, node.eval(FRAME)[0]); // fade-down 0: immediate
    }

    @Test
    void customUniformsInDependencyOrder() {
        Map<String, String> properties = new LinkedHashMap<>();
        // Uses a variable defined after it: order in the file does not matter.
        properties.put("uniform.vec2.texelSize", "vec2(texelX, 1.0 / viewHeight)");
        properties.put("variable.float.texelX", "1.0 / viewWidth");
        properties.put("uniform.int.framemod8", "frameCounter % 8");
        properties.put("uniform.bool.isDesert", "in(biome, BIOME_DESERT)");
        properties.put("uniform.float.snowStorm", "0.0;");
        properties.put("uniform.float.broken", "1 +");
        properties.put("uniform.float.usesBroken", "broken * 2");
        properties.put("variable.float.loopA", "loopB");
        properties.put("variable.float.loopB", "loopA");
        properties.put("uniform.float.mismatch", "vec2(1, 2)");
        properties.put("program.composite.enabled", "true");
        UniformValues values = new UniformValues();
        values.viewWidth = 200;
        values.viewHeight = 100;
        values.frameCounter = 21;
        values.biome = 5;
        CustomUniforms custom = new CustomUniforms(properties, values, name -> name.equals("BIOME_DESERT") ? 5 : -1);
        custom.update();
        assertArrayEquals(new double[]{0.005, 0.01}, custom.uniform("texelSize"), 1e-12);
        assertArrayEquals(new double[]{5}, custom.uniform("framemod8"));
        assertArrayEquals(new double[]{1}, custom.uniform("isDesert"));
        assertArrayEquals(new double[]{0}, custom.uniform("snowStorm"));
        assertNull(custom.uniform("texelX"), "variables are not uniforms");
        assertNull(custom.uniform("broken"));
        assertNull(custom.uniform("usesBroken"));
        assertNull(custom.uniform("mismatch"));
        assertEquals(4, custom.count());
        assertTrue(custom.warnings().stream().anyMatch(w -> w.contains("depends on itself")), custom.warnings().toString());
        assertTrue(custom.warnings().stream().anyMatch(w -> w.contains("usesBroken")), custom.warnings().toString());
        assertEquals("BIOME_DESERT", CustomUniforms.biomeConstant("minecraft", "desert"));
        assertEquals("BIOME_TERRALITH_ALPINE_GROVE", CustomUniforms.biomeConstant("terralith", "alpine_grove"));
    }

    @Test
    void sunFollowsVanillaSky() {
        UniformValues v = new UniformValues(); // identity view: view space = world space
        v.celestialAngle = 0.0F; // noon
        v.updateCelestial();
        assertEquals(0.25F, v.sunAngle, 1e-6);
        assertEquals(0.0F, v.sunPosition.x, 1e-4);
        assertEquals(100.0F, v.sunPosition.y, 1e-4);
        assertEquals(-100.0F, v.moonPosition.y, 1e-4);
        assertEquals(100.0F, v.upPosition.y, 1e-4);
        v.celestialAngle = 0.75F; // sunrise: east (+X)
        v.updateCelestial();
        assertEquals(0.0F, v.sunAngle, 1e-6);
        assertEquals(100.0F, v.sunPosition.x, 1e-3);
        v.celestialAngle = 0.5F; // midnight: the moon is the shadow light, straight up
        v.updateCelestial();
        assertEquals(0.75F, v.sunAngle, 1e-6);
        assertEquals(0.25F, v.shadowAngle, 1e-6);
        assertEquals(100.0F, v.shadowLightPosition.y, 1e-3);
    }

    @Test
    void shadowCameraLooksFromTheLight() {
        UniformValues v = new UniformValues();
        v.cameraPosition.set(0.5, 64.25, -3.0);
        v.celestialAngle = 0.1F;
        v.updateCelestial();
        // As Iris: the shadow camera is at the (snapped) player; 100 blocks towards the light is 100 behind the view.
        Vector3f light = new Vector3f(v.shadowLightPosition).normalize(100.0F);
        float fx = 0.5F, fy = 0.25F, fz = 1.0F; // camera position mod 2
        Vector4f p = v.shadowModelView.transform(new Vector4f(light.x - fx, light.y - fy, light.z - fz, 1));
        assertEquals(0.0F, p.x, 1e-3);
        assertEquals(0.0F, p.y, 1e-3);
        assertEquals(100.0F, p.z, 1e-3);
        // The player is at it, and inside the ortho box (near -100.05, far 156).
        Vector4f player = v.shadowModelView.transform(new Vector4f(-fx, -fy, -fz, 1));
        assertEquals(0.0F, player.z, 1e-3);
        Vector4f clip = v.shadowProjection.transform(new Vector4f(player));
        assertTrue(Math.abs(clip.x) < 1 && Math.abs(clip.y) < 1 && Math.abs(clip.z) < 1, clip.toString());
    }

    @Test
    void halfLifeSmoothing() {
        // 10 ticks = 0.5 s: after 0.5 s half the gap is left.
        assertEquals(120.0F, UniformValues.halfLife(0.0F, 240.0F, 0.5F, 10.0F), 1e-3);
        assertEquals(240.0F, UniformValues.halfLife(0.0F, 240.0F, 0.5F, 0.0F));
        UniformValues v = new UniformValues();
        v.eyeBrightness.set(0, 240);
        v.rainStrength = 1.0F;
        v.updateSmoothed(); // first frame: starts at the current values
        assertEquals(240.0F, v.eyeBrightnessSmooth.y);
        assertEquals(1.0F, v.wetness);
    }

    @Test
    void worldArraysReadEachWorldByFlagValue() {
        UniformValues player = new UniformValues();
        player.cameraPosition.set(1, 2, 3);
        player.dimensionId = 0;
        UniformValues nether = new UniformValues();
        nether.cameraPosition.set(-16, 68, -7);
        nether.dimensionId = -1;
        nether.hasSkyLight = false;
        player.worlds[3] = nether;

        BuiltinUniforms.Builtin camera3 = BuiltinUniforms.worldElement("aetherion_worldCameraPosition", 3);
        BuiltinUniforms.Builtin camera0 = BuiltinUniforms.worldElement("aetherion_worldCameraPosition", 0);
        BuiltinUniforms.Builtin camera5 = BuiltinUniforms.worldElement("aetherion_worldCameraPosition", 5);
        assertArrayEquals(new double[] {-16, 68, -7}, camera3.read(player));
        assertArrayEquals(new double[] {1, 2, 3}, camera0.read(player));
        assertArrayEquals(new double[] {1, 2, 3}, camera5.read(player), "no portal with flag 5: the player's world");
        assertArrayEquals(new double[] {-1}, BuiltinUniforms.worldElement("aetherion_worldDimension", 3).read(player));
        assertArrayEquals(new double[] {0}, BuiltinUniforms.worldElement("aetherion_worldHasSkyLight", 3).read(player));
        assertEquals(16, BuiltinUniforms.worldElement("aetherion_worldModelView", 1).size());
        assertTrue(BuiltinUniforms.isWorldArray("aetherion_worldFogColor"));
        assertNull(BuiltinUniforms.worldElement("cameraPosition", 1));
    }

    @Test
    void cameraVelocityAndPlayerFlags() {
        UniformValues values = new UniformValues();
        values.previousCameraPosition.set(10, 64, 10);
        values.cameraPosition.set(13, 64, 14);
        assertArrayEquals(new double[] {5}, BuiltinUniforms.get("velocity").read(values), "blocks moved since the last frame");
        assertEquals(1, BuiltinUniforms.get("velocity").size());
        assertArrayEquals(new double[] {0}, BuiltinUniforms.get("isElytraFlying").read(values));
        assertArrayEquals(new double[] {0}, BuiltinUniforms.get("heavyFog").read(values));
        values.isElytraFlying = true;
        values.heavyFog = true;
        assertArrayEquals(new double[] {1}, BuiltinUniforms.get("isElytraFlying").read(values));
        assertArrayEquals(new double[] {1}, BuiltinUniforms.get("heavyFog").read(values));
    }

    @Test
    void distantHorizonsProjectionIsTheGamesWithItsPlanes() {
        UniformValues v = new UniformValues();
        org.joml.Matrix4f game = new org.joml.Matrix4f().setPerspective(1.2F, 1.7F, 0.05F, 768.0F);
        v.beginFrame(new org.joml.Matrix4f(), game, 0, 0, 0, 192.0F, 1L);
        assertEquals(192, v.dhRenderDistance);
        assertEquals(game, v.dhProjection);
        v.distantHorizons(20.0F, 5000.0F, 2048);
        assertTrue(v.dhProjection.equals(new org.joml.Matrix4f().setPerspective(1.2F, 1.7F, 20.0F, 5000.0F), 1.0e-3F),
                v.dhProjection.toString());
        assertTrue(new org.joml.Matrix4f(v.dhProjection).mul(v.dhProjectionInverse).equals(new org.joml.Matrix4f(), 1.0e-3F));
        org.joml.Matrix4f last = new org.joml.Matrix4f(v.dhProjection);
        v.beginFrame(new org.joml.Matrix4f(), game, 0, 0, 0, 192.0F, 2L);
        assertEquals(last, v.dhPreviousProjection);
        assertEquals(0.01F, v.dhNear);
        assertEquals(game, v.dhProjection);
    }
}
