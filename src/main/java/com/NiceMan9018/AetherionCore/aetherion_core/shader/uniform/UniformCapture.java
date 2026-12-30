package com.NiceMan9018.AetherionCore.aetherion_core.shader.uniform;

import com.mojang.blaze3d.shaders.FogShape;
import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.Registries;
import net.minecraft.util.Mth;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LightningBolt;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.tags.BiomeTags;
import net.minecraft.world.level.biome.Biome;
import net.neoforged.neoforge.common.Tags;
import net.minecraft.world.phys.Vec3;

/**
 * Fills a {@link UniformValues} from Minecraft (Phase 4b.4), in three parts so a portal world can
 * reuse the first one in 4b.6:
 * <ul>
 *   <li>{@link #captureWorld}: time, weather, sky, biome, light at the eye, lightning; from the
 *       given level only, never {@code Minecraft.level};</li>
 *   <li>{@link #captureViewer}: the local player and options (effects, health, held items,
 *       medium around the camera); the same for every context;</li>
 *   <li>{@link #captureVanillaFog}: the fog vanilla set up for the player's world.</li>
 * </ul>
 * Render thread only.
 */
public final class UniformCapture {
    private UniformCapture() {
    }

    public static void captureWorld(UniformValues v, ClientLevel level, Vec3 camera, float partialTick) {
        var dimension = level.dimension();
        v.dimensionId = dimension == net.minecraft.world.level.Level.NETHER ? -1
                : dimension == net.minecraft.world.level.Level.OVERWORLD ? 0
                : dimension == net.minecraft.world.level.Level.END ? 1 : 2;
        v.hasSkyLight = level.dimensionType().hasSkyLight();
        v.dayTime = level.getDayTime();
        v.moonPhase = level.getMoonPhase();
        v.celestialAngle = level.getTimeOfDay(partialTick);
        v.rainStrength = level.getRainLevel(partialTick);
        v.thunderStrength = level.getThunderLevel(partialTick);
        Vec3 sky = level.getSkyColor(camera, partialTick);
        v.skyColor.set((float) sky.x, (float) sky.y, (float) sky.z);
        v.cloudHeight = level.effects().getCloudHeight();

        BlockPos pos = BlockPos.containing(camera);
        Holder<Biome> biome = level.getBiome(pos);
        v.biome = level.registryAccess().registryOrThrow(Registries.BIOME).getId(biome.value());
        v.biomePrecipitation = switch (biome.value().getPrecipitationAt(pos)) {
            case NONE -> 0;
            case RAIN -> 1;
            case SNOW -> 2;
        };
        v.biomeCategory = CustomUniforms.CATEGORIES.indexOf(category(biome));
        v.temperature = biome.value().getBaseTemperature();
        v.rainfall = biome.value().getModifiedClimateSettings().downfall();

        int light = level.isLoaded(pos) ? LevelRenderer.getLightColor(level, pos) : 0xF000F0;
        v.eyeBrightness.set(light & 0xFFFF, light >>> 16 & 0xFFFF);

        v.lightningBoltPosition.set(0, 0, 0, 0);
        for (Entity entity : level.entitiesForRendering()) {
            if (entity instanceof LightningBolt bolt) {
                Vec3 p = bolt.getPosition(partialTick);
                v.lightningBoltPosition.set((float) (p.x - camera.x), (float) (p.y - camera.y), (float) (p.z - camera.z), 1.0F);
                break;
            }
        }
    }

    public static void captureViewer(UniformValues v, Minecraft minecraft, Camera camera, float partialTick) {
        v.isEyeInWater = switch (camera.getFluidInCamera()) {
            case WATER -> 1;
            case LAVA -> 2;
            case POWDER_SNOW -> 3;
            default -> 0;
        };
        v.screenBrightness = minecraft.options.gamma().get().floatValue();
        v.hideGui = minecraft.options.hideGui;
        LocalPlayer player = minecraft.player;
        if (player == null) {
            return;
        }
        Vec3 eye = player.getEyePosition(partialTick);
        v.eyePosition.set(eye.x, eye.y, eye.z);
        Vec3 look = player.getViewVector(partialTick);
        v.playerLookVector.set((float) look.x, (float) look.y, (float) look.z);
        float bodyYaw = Mth.lerp(partialTick, player.yBodyRotO, player.yBodyRot) * Mth.DEG_TO_RAD;
        v.playerBodyVector.set(-Mth.sin(bodyYaw), 0.0F, Mth.cos(bodyYaw));

        MobEffectInstance blindness = player.getEffect(MobEffects.BLINDNESS);
        v.blindness = blindness == null ? 0.0F
                : blindness.isInfiniteDuration() ? 1.0F : Math.min(1.0F, blindness.getDuration() / 20.0F);
        float darknessScale = minecraft.options.darknessEffectScale().get().floatValue();
        MobEffectInstance darkness = player.getEffect(MobEffects.DARKNESS);
        float darknessGamma = (darkness == null ? 0.0F : darkness.getBlendFactor(player, partialTick)) * darknessScale;
        v.darknessFactor = darknessGamma;
        // Vanilla's lightmap pulse (LightTexture.calculateDarknessScale).
        v.darknessLightFactor = Math.max(0.0F, Mth.cos((player.tickCount - partialTick) * Mth.PI * 0.025F)
                * 0.45F * darknessGamma) * darknessScale;
        v.nightVision = player.hasEffect(MobEffects.NIGHT_VISION) ? GameRenderer.getNightVisionScale(player, partialTick) : 0.0F;
        v.playerMood = player.getCurrentMood();

        v.heldBlockLightValue = lightOf(player.getMainHandItem());
        v.heldBlockLightValue2 = lightOf(player.getOffhandItem());
        v.heldItemId = com.NiceMan9018.AetherionCore.aetherion_core.material.PackIds.item(player.getMainHandItem());
        v.heldItemId2 = com.NiceMan9018.AetherionCore.aetherion_core.material.PackIds.item(player.getOffhandItem());

        v.maxPlayerHealth = player.getMaxHealth();
        v.currentPlayerHealth = v.maxPlayerHealth > 0 ? player.getHealth() / v.maxPlayerHealth : 0.0F;
        v.maxPlayerHunger = 20.0F;
        v.currentPlayerHunger = player.getFoodData().getFoodLevel() / 20.0F;
        v.maxPlayerAir = player.getMaxAirSupply();
        v.currentPlayerAir = v.maxPlayerAir > 0 ? Math.max(0, player.getAirSupply()) / v.maxPlayerAir : 0.0F;
        v.isAlive = player.isAlive();
        v.isHurt = player.hurtTime > 0;
        v.isInvisible = player.isInvisible();
        v.isBurning = player.isOnFire();
        v.isOnGround = player.onGround();
        v.isSneaking = player.isCrouching();
        v.isSprinting = player.isSprinting();
        v.isElytraFlying = player.isFallFlying();
        // The boss fog of the dragon fight (and the Wither's), as vanilla's FogRenderer reads it.
        v.heavyFog = minecraft.gui.getBossOverlay().shouldCreateWorldFog();
    }

    /** Fog as vanilla set it up for the player's world: read after the opaque terrain. */
    public static void captureVanillaFog(UniformValues v) {
        float[] color = RenderSystem.getShaderFogColor();
        v.fogColor.set(color[0], color[1], color[2], color[3]);
        v.fogStart = RenderSystem.getShaderFogStart();
        v.fogEnd = RenderSystem.getShaderFogEnd();
        v.fogShape = RenderSystem.getShaderFogShape() == FogShape.CYLINDER ? 1 : 0;
        v.fogDensity = 0.0F; // linear fog only in modern versions
    }

    /** The biome's kind for {@code biome_category}, from its tags: the game itself no longer has categories. */
    private static String category(Holder<Biome> biome) {
        if (biome.is(BiomeTags.IS_NETHER)) return "NETHER";
        if (biome.is(BiomeTags.IS_END)) return "THE_END";
        if (biome.is(Tags.Biomes.IS_MUSHROOM)) return "MUSHROOM";
        if (biome.is(Tags.Biomes.IS_UNDERGROUND)) return "UNDERGROUND";
        if (biome.is(BiomeTags.IS_RIVER)) return "RIVER";
        if (biome.is(BiomeTags.IS_OCEAN)) return "OCEAN";
        if (biome.is(BiomeTags.IS_BEACH)) return "BEACH";
        if (biome.is(Tags.Biomes.IS_SWAMP)) return "SWAMP";
        if (biome.is(BiomeTags.IS_JUNGLE)) return "JUNGLE";
        if (biome.is(BiomeTags.IS_BADLANDS)) return "MESA";
        if (biome.is(BiomeTags.IS_SAVANNA)) return "SAVANNA";
        if (biome.is(Tags.Biomes.IS_DESERT)) return "DESERT";
        if (biome.is(BiomeTags.IS_TAIGA)) return "TAIGA";
        if (biome.is(BiomeTags.IS_HILL)) return "EXTREME_HILLS";
        if (biome.is(BiomeTags.IS_MOUNTAIN)) return "MOUNTAIN";
        if (biome.is(BiomeTags.IS_FOREST)) return "FOREST";
        if (biome.is(Tags.Biomes.IS_ICY) || biome.is(Tags.Biomes.IS_SNOWY)) return "ICY";
        return biome.is(Tags.Biomes.IS_PLAINS) ? "PLAINS" : "NONE";
    }

    private static int lightOf(ItemStack stack) {
        return stack.getItem() instanceof BlockItem item ? item.getBlock().defaultBlockState().getLightEmission() : 0;
    }
}
