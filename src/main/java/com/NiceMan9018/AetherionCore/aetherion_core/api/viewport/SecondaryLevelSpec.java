package com.NiceMan9018.AetherionCore.aetherion_core.api.viewport;

import com.NiceMan9018.AetherionCore.aetherion_core.api.AetherionApi;
import java.util.Objects;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.dimension.DimensionType;

/**
 * What the client needs to build a secondary {@code ClientLevel}. The server never tells a
 * client about another dimension's type, so the feed supplies it.
 *
 * @param dimensionType  key into the client's synced dimension-type registry
 * @param biomeZoomSeed  the hashed seed vanilla sends at login ({@code BiomeManager.obfuscateSeed})
 * @param flat           superflat world (affects sky and fog)
 */
public record SecondaryLevelSpec(ResourceKey<DimensionType> dimensionType, long biomeZoomSeed, boolean flat) {
    public SecondaryLevelSpec {
        Objects.requireNonNull(dimensionType, "dimensionType");
    }

    /** Uses the current world's biome seed, which is the same for every dimension of a world. */
    public static SecondaryLevelSpec sameWorldAsPlayer(ResourceKey<DimensionType> dimensionType) {
        return new SecondaryLevelSpec(dimensionType, AetherionApi.biomeZoomSeed(), false);
    }
}
