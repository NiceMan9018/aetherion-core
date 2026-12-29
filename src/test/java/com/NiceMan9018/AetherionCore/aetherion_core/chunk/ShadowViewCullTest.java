package com.NiceMan9018.AetherionCore.aetherion_core.chunk;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Random;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.joml.Vector4f;
import org.junit.jupiter.api.Test;

class ShadowViewCullTest {
    private static final float SLACK = 8.0F;
    private static final float TURN = 0.01F;

    private static Matrix4f projection() {
        return new Matrix4f().perspective((float) Math.toRadians(70.0), 16.0F / 9.0F, 0.05F, 768.0F);
    }

    private static Matrix4f randomRotation(Random random) {
        return new Matrix4f().rotateX((float) ((random.nextDouble() - 0.5) * Math.PI))
                .rotateY((float) (random.nextDouble() * 2 * Math.PI));
    }

    private static boolean keeps(ShadowViewCull cull, Vector3f p) {
        return cull.mayShadowView(p.x - 8, p.y - 8, p.z - 8, p.x + 8, p.y + 8, p.z + 8);
    }

    /** From points in the view back towards the light: whatever stands there must be kept. */
    @Test
    void keepsEverythingThatShadowsTheView() {
        Random random = new Random(1);
        for (int round = 0; round < 400; round++) {
            Matrix4f view = randomRotation(random);
            Matrix4f shadowView = randomRotation(random);
            ShadowViewCull cull = new ShadowViewCull();
            cull.set(view, projection(), shadowView, ShadowViewCull.TURN_DEGREES, SLACK, TURN);
            // The commands stay in use while the camera moves and turns a little and the light moves on.
            Vector3f moved = new Vector3f(random.nextFloat(), random.nextFloat(), random.nextFloat())
                    .mul(2 * SLACK).sub(SLACK, SLACK, SLACK);
            Matrix4f turned = new Matrix4f().rotateY((float) Math.toRadians((random.nextDouble() - 0.5) * 16)).mul(view);
            Matrix4f inverse = projection().mul(turned).invert();
            Vector3f toLight = new Vector3f(shadowView.m02(), shadowView.m12(), shadowView.m22());
            toLight.add((random.nextFloat() - 0.5F) * 2 * TURN, (random.nextFloat() - 0.5F) * 2 * TURN,
                    (random.nextFloat() - 0.5F) * 2 * TURN).normalize();
            for (int i = 0; i < 200; i++) {
                Vector4f ndc = new Vector4f(random.nextFloat() * 2 - 1, random.nextFloat() * 2 - 1, -1, 1).mul(inverse);
                Vector3f seen = new Vector3f(ndc.x, ndc.y, ndc.z).div(ndc.w).normalize().mul(random.nextFloat() * 192);
                Vector3f caster = seen.add(moved).add(new Vector3f(toLight).mul(random.nextFloat() * 256));
                assertTrue(keeps(cull, caster), "round " + round + " lost a caster at " + caster);
            }
        }
    }

    /** Vanilla's first frame had a field of view of 0: no view to cull against, so everything stays. */
    @Test
    void viewWithoutAngleCullsNothing() {
        ShadowViewCull cull = new ShadowViewCull();
        Matrix4f flat = new Matrix4f().perspective(0.0F, 16.0F / 9.0F, 0.05F, 768.0F);
        cull.set(new Matrix4f(), flat, randomRotation(new Random(3)), 0.0F, 0.0F, 0.0F);
        assertTrue(keeps(cull, new Vector3f(0, 0, 500)));
    }

    /** The view as it is, as the pick from the candidates uses it. */
    @Test
    void exactViewKeepsEverythingThatShadowsIt() {
        Random random = new Random(2);
        for (int round = 0; round < 400; round++) {
            Matrix4f view = randomRotation(random);
            Matrix4f shadowView = randomRotation(random);
            ShadowViewCull cull = new ShadowViewCull();
            cull.set(view, projection(), shadowView, 0.0F, 0.0F, 0.0F);
            Matrix4f inverse = projection().mul(view).invert();
            Vector3f toLight = new Vector3f(shadowView.m02(), shadowView.m12(), shadowView.m22());
            for (int i = 0; i < 200; i++) {
                Vector4f ndc = new Vector4f(random.nextFloat() * 2 - 1, random.nextFloat() * 2 - 1, -1, 1).mul(inverse);
                Vector3f seen = new Vector3f(ndc.x, ndc.y, ndc.z).div(ndc.w).normalize().mul(1 + random.nextFloat() * 192);
                Vector3f caster = seen.add(new Vector3f(toLight).mul(random.nextFloat() * 256));
                assertTrue(keeps(cull, caster), "round " + round + " lost a caster at " + caster);
            }
        }
    }

    /** Letting go of a spyglass widens the view without turning the camera. */
    @Test
    void zoomingOutMakesTheCandidatesStale() {
        Matrix4f view = new Matrix4f();
        Matrix4f shadowView = new Matrix4f().rotateX(1.0F);
        ShadowViewCull cull = new ShadowViewCull();
        Matrix4f zoomed = new Matrix4f().perspective((float) Math.toRadians(7.0), 16.0F / 9.0F, 0.05F, 768.0F);
        cull.set(view, zoomed, shadowView, ShadowViewCull.TURN_DEGREES, SLACK, TURN);
        cull.markBuilt();
        assertFalse(cull.stale());
        cull.set(view, projection(), shadowView, ShadowViewCull.TURN_DEGREES, SLACK, TURN);
        assertTrue(cull.stale());
    }

    /** Beside the view, on the side the light comes from: only a plane through the view's outline drops it. */
    @Test
    void leavesOutWhatPassesBesideTheView() {
        Matrix4f view = new Matrix4f(); // looking along -Z
        // Light from above, behind and to the right.
        Matrix4f shadowView = new Matrix4f().lookAlong(new Vector3f(-1, -1, -0.5F).normalize(), new Vector3f(0, 0, -1));
        ShadowViewCull cull = new ShadowViewCull();
        cull.set(view, projection(), shadowView, ShadowViewCull.TURN_DEGREES, SLACK, TURN);
        assertTrue(keeps(cull, new Vector3f(60, 60, -50)), "its shadow falls into the view");
        assertFalse(keeps(cull, new Vector3f(150, 0, 20)), "its shadow passes below the view");
    }
}
