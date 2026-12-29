package com.NiceMan9018.AetherionCore.aetherion_core.portal;

import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.DimensionSpecialEffects;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.util.Mth;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.level.dimension.DimensionType;
import org.joml.Vector3f;

/**
 * A secondary world's own 16×16 lightmap. Vanilla's {@code LightTexture} reads {@code Minecraft.level},
 * so seen through a portal the Nether would get the Overworld's night sky light and vice versa.
 * This follows vanilla's lightmap formula, but with sky darkening, dimension ambient light and
 * dimension effects taken from the secondary level. Player-side terms that follow the viewer
 * (night vision, gamma) are kept; the darkness pulse, boss-fog darkening and torch flicker are left
 * out. Render thread only.
 */
final class ContextLightmap implements AutoCloseable {
    private static final float BLOCK_LIGHT_FACTOR = 1.5F; // vanilla's flicker centre
    private static final Vector3f WHITE = new Vector3f(1.0F, 1.0F, 1.0F);
    private static final Vector3f GREY = new Vector3f(0.75F, 0.75F, 0.75F);
    private static final Vector3f BRIGHT = new Vector3f(0.99F, 1.12F, 1.0F);

    private final DynamicTexture texture = new DynamicTexture(16, 16, false);
    private final NativeImage pixels = texture.getPixels();
    private final Vector3f skyTint = new Vector3f();
    private final Vector3f color = new Vector3f();
    private final Vector3f scratch = new Vector3f();

    ContextLightmap() {
        texture.setFilter(true, false); // linear, like vanilla's turnOnLightLayer
    }

    int id() {
        return texture.getId();
    }

    void update(Minecraft minecraft, ClientLevel level, float partialTick) {
        float skyDarken = level.getSkyDarken(1.0F);
        float skyFactor = level.getSkyFlashTime() > 0 ? 1.0F : skyDarken * 0.95F + 0.05F;
        LocalPlayer player = minecraft.player;
        float nightVision = player != null && player.hasEffect(MobEffects.NIGHT_VISION)
                ? GameRenderer.getNightVisionScale(player, partialTick) : 0.0F;
        float gamma = minecraft.options.gamma().get().floatValue();
        DimensionType type = level.dimensionType();
        DimensionSpecialEffects effects = level.effects();
        boolean bright = effects.forceBrightLightmap();
        skyTint.set(skyDarken, skyDarken, 1.0F).lerp(WHITE, 0.35F);

        for (int sky = 0; sky < 16; sky++) {
            for (int block = 0; block < 16; block++) {
                float skyLight = brightness(type, sky) * skyFactor;
                float blockLight = brightness(type, block) * BLOCK_LIGHT_FACTOR;
                color.set(blockLight, blockLight * ((blockLight * 0.6F + 0.4F) * 0.6F + 0.4F),
                        blockLight * (blockLight * blockLight * 0.6F + 0.4F));
                if (bright) {
                    color.lerp(BRIGHT, 0.25F);
                    clamp(color);
                } else {
                    color.add(scratch.set(skyTint).mul(skyLight));
                    color.lerp(GREY, 0.04F);
                }
                effects.adjustLightmapColors(level, partialTick, skyDarken, BLOCK_LIGHT_FACTOR, skyLight, block, sky, color);
                if (nightVision > 0.0F) {
                    float max = Math.max(color.x, Math.max(color.y, color.z));
                    if (max < 1.0F) {
                        color.lerp(scratch.set(color).mul(1.0F / max), nightVision);
                    }
                }
                if (!bright) {
                    clamp(color);
                }
                scratch.set(notGamma(color.x), notGamma(color.y), notGamma(color.z));
                color.lerp(scratch, Math.max(0.0F, gamma));
                color.lerp(GREY, 0.04F);
                clamp(color);
                int r = (int) (color.x * 255.0F);
                int g = (int) (color.y * 255.0F);
                int b = (int) (color.z * 255.0F);
                pixels.setPixelRGBA(block, sky, 0xFF000000 | b << 16 | g << 8 | r);
            }
        }
        texture.upload();
    }

    private static float brightness(DimensionType type, int level) {
        float f = level / 15.0F;
        return Mth.lerp(type.ambientLight(), f / (4.0F - 3.0F * f), 1.0F);
    }

    private static float notGamma(float value) {
        float f = 1.0F - value;
        return 1.0F - f * f * f * f;
    }

    private static void clamp(Vector3f c) {
        c.set(Mth.clamp(c.x, 0.0F, 1.0F), Mth.clamp(c.y, 0.0F, 1.0F), Mth.clamp(c.z, 0.0F, 1.0F));
    }

    @Override
    public void close() {
        texture.close();
    }
}
