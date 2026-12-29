package com.NiceMan9018.AetherionCore.aetherion_core.portal;

import com.NiceMan9018.AetherionCore.aetherion_core.chunk.FogParams;
import com.mojang.blaze3d.shaders.FogShape;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.DimensionSpecialEffects;
import net.minecraft.util.CubicSampler;
import net.minecraft.util.Mth;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.biome.BiomeManager;
import net.minecraft.world.level.material.FogType;
import net.minecraft.world.phys.Vec3;

/**
 * Fog and sky colours of a secondary world, computed from that world alone. Vanilla's
 * {@code FogRenderer} keeps its result in static fields and reads the camera entity, so it cannot
 * be run for a second world without disturbing the first. This follows its formulas for the cases a
 * portal view meets: open air (biome fog colour, sky colour, rain, thunder, void darkness), foggy
 * dimensions such as the Nether, water and lava around the virtual camera. Mob effect fog is
 * left out. Render thread only.
 */
final class ContextFog {
    final FogParams fog = new FogParams();
    /** Colour of the sky straight up; equals the fog colour for dimensions without a normal sky. */
    final float[] sky = new float[4];
    boolean skyGradient;

    /**
     * How far the fog is laid out for, in chunks. Fog that hides the end of the terrain follows what is drawn. The
     * Nether's is part of the place: it is as thick as after walking through, so it follows the player's own distance.
     */
    int sight;
    /** The same for packs in Aetherion's own format: they go by the dimension, and the End's haze is part of the place, too. */
    int packSight;

    /**
     * @param radiusChunks how far this world is drawn
     * @param playerRadius the player's own render distance
     */
    void update(ClientLevel level, Vec3 camera, FogType medium, float partialTick, int radiusChunks, int playerRadius, Vec3 look) {
        boolean foggy = medium == FogType.NONE && level.effects().isFoggyAt(Mth.floor(camera.x), Mth.floor(camera.y));
        sight = foggy ? Math.max(radiusChunks, playerRadius) : radiusChunks;
        boolean hazy = level.dimension() == Level.NETHER || level.dimension() == Level.END;
        packSight = hazy ? Math.max(radiusChunks, playerRadius) : radiusChunks;
        float distance = sight * 16.0F;
        float r, g, b;
        switch (medium) {
            case WATER -> {
                int c = level.getBiome(net.minecraft.core.BlockPos.containing(camera)).value().getWaterFogColor();
                r = (c >> 16 & 0xFF) / 255.0F;
                g = (c >> 8 & 0xFF) / 255.0F;
                b = (c & 0xFF) / 255.0F;
                fog.start = -8.0F;
                fog.end = Math.min(96.0F, distance);
                fog.shape = FogShape.CYLINDER;
            }
            case LAVA -> {
                r = 0.6F;
                g = 0.1F;
                b = 0.0F;
                fog.start = 0.0F;
                fog.end = 1.0F;
                fog.shape = FogShape.SPHERE;
            }
            case POWDER_SNOW -> {
                r = 0.623F;
                g = 0.734F;
                b = 0.785F;
                fog.start = 0.0F;
                fog.end = 2.0F;
                fog.shape = FogShape.SPHERE;
            }
            default -> {
                float[] c = airFogColor(level, camera, partialTick, sight, look);
                r = c[0];
                g = c[1];
                b = c[2];
                if (foggy) {
                    fog.start = Math.min(distance * 0.05F, radiusChunks * 8.0F);
                    fog.end = Math.min(Math.min(distance, 192.0F) * 0.5F, radiusChunks * 16.0F);
                    fog.shape = FogShape.SPHERE;
                } else {
                    fog.start = distance - Mth.clamp(distance / 10.0F, 4.0F, 64.0F);
                    fog.end = distance;
                    fog.shape = FogShape.CYLINDER;
                }
            }
        }
        if (medium != FogType.LAVA && medium != FogType.POWDER_SNOW) {
            // Darker towards the bottom of the world, like vanilla's void fog.
            float voidFactor = (float) (camera.y - level.getMinBuildHeight()) * level.getLevelData().getClearColorScale();
            if (voidFactor < 1.0F) {
                voidFactor = Math.max(0.0F, voidFactor);
                voidFactor *= voidFactor;
                r *= voidFactor;
                g *= voidFactor;
                b *= voidFactor;
            }
        }
        fog.color[0] = r;
        fog.color[1] = g;
        fog.color[2] = b;
        fog.color[3] = 1.0F;

        skyGradient = medium == FogType.NONE && level.effects().skyType() == DimensionSpecialEffects.SkyType.NORMAL;
        if (skyGradient) {
            Vec3 s = level.getSkyColor(camera, partialTick);
            sky[0] = (float) s.x;
            sky[1] = (float) s.y;
            sky[2] = (float) s.z;
        } else {
            sky[0] = r;
            sky[1] = g;
            sky[2] = b;
        }
        sky[3] = 1.0F;
    }

    private final float[] air = new float[3];

    private float[] airFogColor(ClientLevel level, Vec3 camera, float partialTick, int radiusChunks, Vec3 look) {
        float skyBlend = 1.0F - (float) Math.pow(0.25F + 0.75F * radiusChunks / 32.0F, 0.25);
        Vec3 skyColor = level.getSkyColor(camera, partialTick);
        float daylight = Mth.clamp(Mth.cos(level.getTimeOfDay(partialTick) * Mth.TWO_PI) * 2.0F + 0.5F, 0.0F, 1.0F);
        BiomeManager biomes = level.getBiomeManager();
        DimensionSpecialEffects effects = level.effects();
        Vec3 sample = camera.subtract(2.0, 2.0, 2.0).scale(0.25);
        Vec3 fogColor = CubicSampler.gaussianSampleVec3(sample, (x, y, z) -> effects.getBrightnessDependentFogColor(
                Vec3.fromRGB24(biomes.getNoiseBiomeAtQuart(x, y, z).value().getFogColor()), daylight));
        float r = (float) fogColor.x;
        float g = (float) fogColor.y;
        float b = (float) fogColor.z;
        if (radiusChunks >= 4) {
            // Towards the sun, the colour of sunrise and sunset.
            float towards = (float) look.x * (Mth.sin(level.getSunAngle(partialTick)) > 0.0F ? -1.0F : 1.0F);
            float[] sunrise = towards > 0.0F ? effects.getSunriseColor(level.getTimeOfDay(partialTick), partialTick) : null;
            if (sunrise != null) {
                towards *= sunrise[3];
                r = r * (1.0F - towards) + sunrise[0] * towards;
                g = g * (1.0F - towards) + sunrise[1] * towards;
                b = b * (1.0F - towards) + sunrise[2] * towards;
            }
        }
        r += ((float) skyColor.x - r) * skyBlend;
        g += ((float) skyColor.y - g) * skyBlend;
        b += ((float) skyColor.z - b) * skyBlend;
        float rain = level.getRainLevel(partialTick);
        if (rain > 0.0F) {
            float rg = 1.0F - rain * 0.5F;
            r *= rg;
            g *= rg;
            b *= 1.0F - rain * 0.4F;
        }
        float thunder = level.getThunderLevel(partialTick);
        if (thunder > 0.0F) {
            float t = 1.0F - thunder * 0.5F;
            r *= t;
            g *= t;
            b *= t;
        }
        air[0] = r;
        air[1] = g;
        air[2] = b;
        return air;
    }
}
