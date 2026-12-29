package com.NiceMan9018.AetherionCore.aetherion_core.chunk;

import com.mojang.blaze3d.shaders.FogShape;
import com.mojang.blaze3d.systems.RenderSystem;

/**
 * The fog one world is drawn with. The player's world takes it from vanilla's {@link RenderSystem}
 * state; a secondary world computes its own ({@code portal.ContextFog}), so the two never mix.
 * Mutable and reused; render thread only.
 */
public final class FogParams {
    public float start;
    public float end;
    public FogShape shape = FogShape.SPHERE;
    public final float[] color = new float[4];

    /** Copies the fog vanilla's FogRenderer set up for the current pass. */
    public FogParams captureVanilla() {
        start = RenderSystem.getShaderFogStart();
        end = RenderSystem.getShaderFogEnd();
        shape = RenderSystem.getShaderFogShape();
        float[] c = RenderSystem.getShaderFogColor();
        System.arraycopy(c, 0, color, 0, 4);
        return this;
    }

    /** Writes these values into vanilla's state, for vanilla shaders drawn inside a secondary pass. */
    public void applyToVanilla() {
        RenderSystem.setShaderFogStart(start);
        RenderSystem.setShaderFogEnd(end);
        RenderSystem.setShaderFogShape(shape);
        RenderSystem.setShaderFogColor(color[0], color[1], color[2], color[3]);
    }

    public FogParams set(FogParams other) {
        start = other.start;
        end = other.end;
        shape = other.shape;
        System.arraycopy(other.color, 0, color, 0, 4);
        return this;
    }

    public boolean cylinder() {
        return shape == FogShape.CYLINDER;
    }

    public boolean opaque() {
        return color[3] >= 0.999F;
    }
}
