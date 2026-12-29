package com.NiceMan9018.AetherionCore.aetherion_core.world.secondary;

import com.NiceMan9018.AetherionCore.aetherion_core.api.viewport.SecondaryLevelSpec;
import com.NiceMan9018.AetherionCore.aetherion_core.core.RenderThread;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.dimension.DimensionType;

/**
 * Builds a secondary {@link ClientLevel}. The constructor posts {@code LevelEvent.Load}; while
 * {@link #isConstructing()} is true the {@code ClientLevelMixin} swallows that post and marks
 * the level as secondary.
 */
public final class SecondaryLevelFactory {
    /** Render-thread-only, so a plain static is enough. */
    private static boolean constructing;

    private SecondaryLevelFactory() {
    }

    public static boolean isConstructing() {
        return constructing;
    }

    public static ClientLevel create(Minecraft minecraft, ResourceKey<Level> dimension, SecondaryLevelSpec spec,
                                     int chunkRadius, DetachedLevelRenderer renderer) {
        RenderThread.check();
        ClientLevel primary = minecraft.level;
        ClientPacketListener connection = minecraft.getConnection();
        if (primary == null || connection == null) {
            throw new IllegalStateException("A secondary level needs a loaded world");
        }
        Holder<DimensionType> type = connection.registryAccess()
                .registryOrThrow(Registries.DIMENSION_TYPE)
                .getHolder(spec.dimensionType())
                .orElseThrow(() -> new IllegalArgumentException("Unknown dimension type " + spec.dimensionType().location()));

        ClientLevel.ClientLevelData data = new ClientLevel.ClientLevelData(
                primary.getDifficulty(), primary.getLevelData().isHardcore(), spec.flat());

        constructing = true;
        try {
            return new ClientLevel(connection, data, dimension, type, chunkRadius, chunkRadius,
                    minecraft::getProfiler, renderer, false, spec.biomeZoomSeed());
        } finally {
            constructing = false;
        }
    }
}
