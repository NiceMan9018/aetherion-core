package com.NiceMan9018.AetherionCore.aetherion_core.shader;

/**
 * How vanilla's block lighting is baked into meshes while a shader pack draws the world (IP.2), as
 * Iris does. Read from any thread (mesh workers, mixins); set on the render thread when the terrain
 * renderer is built for a world, before its sections are meshed.
 * <ul>
 *   <li>{@code oldLighting} (pack property, default false): when false, faces get no directional
 *       shade ({@code ClientLevel.getShade} as if unshaded), for blocks and fluids.</li>
 *   <li>{@code const float ambientOcclusionLevel} (0–1, default 1): scales vanilla's ambient
 *       occlusion: a block's shade brightness {@code b} becomes {@code 1 - level * (1 - b)}.</li>
 *   <li>{@code separateAo} (pack property, default false): the AO factor goes into the vertex
 *       colour's alpha instead of darkening its RGB, so the pack applies it itself.</li>
 * </ul>
 * Without a pack all three keep vanilla's behaviour.
 */
public final class TerrainLighting {
    private static volatile boolean directionalShading = true;
    private static volatile float ambientOcclusionLevel = 1.0F;
    private static volatile boolean separateAo;

    private TerrainLighting() {
    }

    public static void set(boolean oldLighting, float aoLevel, boolean separate) {
        directionalShading = oldLighting;
        ambientOcclusionLevel = Math.max(0.0F, Math.min(1.0F, aoLevel));
        separateAo = separate;
    }

    public static void reset() {
        directionalShading = true;
        ambientOcclusionLevel = 1.0F;
        separateAo = false;
    }

    /** Changes when a mesh built now would be lit differently. */
    public static int fingerprint() {
        return Float.floatToIntBits(ambientOcclusionLevel) * 31 + (directionalShading ? 1 : 0) + (separateAo ? 2 : 0);
    }

    public static boolean directionalShading() {
        return directionalShading;
    }

    public static float ambientOcclusionLevel() {
        return ambientOcclusionLevel;
    }

    public static boolean separateAo() {
        return separateAo;
    }
}
