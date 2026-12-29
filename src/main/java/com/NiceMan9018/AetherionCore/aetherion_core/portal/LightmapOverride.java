package com.NiceMan9018.AetherionCore.aetherion_core.portal;

/**
 * While non-zero, {@code LightTextureMixin} binds this texture instead of the player's lightmap, so
 * vanilla shaders drawn inside a secondary world's pass (block entities) are lit by that world.
 * Kept in its own tiny class so the mixin's check never loads the portal renderer. Render thread only.
 */
public final class LightmapOverride {
    public static int texture;

    private LightmapOverride() {
    }
}
