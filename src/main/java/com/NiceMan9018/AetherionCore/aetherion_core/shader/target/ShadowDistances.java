package com.NiceMan9018.AetherionCore.aetherion_core.shader.target;

/**
 * IP.4: how far from the camera the shadow pass draws, as Iris does it, in blocks.
 *
 * @param max  half size of the box around the camera outside which nothing is drawn; infinite for no limit
 * @param safe half size of the box inside which nothing is view culled ({@code shadow.culling=reversed});
 *             0 for none
 * @param view whether what lies outside {@code safe} is left out when its shadow cannot reach the view
 */
public record ShadowDistances(float max, float safe, boolean view) {
    /**
     * @param culling        {@code shadow.culling}
     * @param voxelizes      a shadow geometry shader or custom images: distance culling unless the pack says otherwise
     * @param shadowDistance the pack's {@code shadowDistance} (after the player's cap)
     * @param voxelDistance  {@code voxelDistance}
     * @param multiplier     {@code shadowDistanceRenderMul} (times {@code entityShadowDistanceMul} for entities);
     *                       negative: not set
     * @param renderDistance the render distance
     */
    public static ShadowDistances of(ShadowSettings.Culling culling, boolean voxelizes, float shadowDistance,
                                     float voxelDistance, float multiplier, float renderDistance) {
        if (culling == ShadowSettings.Culling.DISTANCE || culling == ShadowSettings.Culling.DEFAULT && voxelizes) {
            float max = shadowDistance * multiplier;
            return new ShadowDistances(max > 0.0F && max <= renderDistance ? max : Float.POSITIVE_INFINITY, 0.0F, false);
        }
        if (culling == ShadowSettings.Culling.REVERSED) {
            float mul = multiplier < 0.0F ? 1.0F : multiplier;
            return new ShadowDistances(shadowDistance * mul, voxelDistance * mul, true);
        }
        float max = shadowDistance * multiplier;
        return new ShadowDistances(multiplier >= 0.0F && max < renderDistance ? max : Float.POSITIVE_INFINITY, 0.0F, true);
    }
}
