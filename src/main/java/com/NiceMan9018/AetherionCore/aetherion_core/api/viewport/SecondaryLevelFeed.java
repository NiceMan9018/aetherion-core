package com.NiceMan9018.AetherionCore.aetherion_core.api.viewport;

import net.minecraft.world.level.ChunkPos;

/**
 * Supplies a secondary dimension's data. Aetherion never asks the server for another dimension
 * itself; a companion mod (e.g. transitional_gateways) implements this, usually backed by its own
 * server-side chunk tracker and custom payloads.
 *
 * <p>Lifecycle, all on the render thread: {@link #spec()} → {@link #attach} →
 * ({@link #updateFocus} / {@link #clientTick})* → {@link #detach}.
 */
public interface SecondaryLevelFeed {

    SecondaryLevelSpec spec();

    /** Start delivering data into {@code sink}. The sink may be kept and used from any thread. */
    void attach(SecondaryLevelSink sink);

    /**
     * The virtual camera now sits in {@code center}; chunks within {@code radius} (Chebyshev
     * distance) are wanted and everything else may be unloaded.
     */
    void updateFocus(ChunkPos center, int radius);

    /** Called once per client tick while attached. */
    default void clientTick() {
    }

    /**
     * Whether this dimension's level may become the player's own world when the player respawns
     * into it (fast dimension swap): the level, with its chunks, is kept instead of a new, empty one
     * being built, and this feed is detached. Only feeds whose data is exactly what the server would
     * send for the player's own world (whole chunks of the same server) should allow it.
     */
    default boolean promotable() {
        return false;
    }

    /** The level has just become the player's world ({@link #promotable}); {@link #detach} follows. */
    default void promoted() {
    }

    /** Stop delivering and release resources. The sink must not be used afterwards. */
    void detach();

    /** A feed that never delivers anything: the level exists but stays empty (sky only). */
    static SecondaryLevelFeed empty(SecondaryLevelSpec spec) {
        return new SecondaryLevelFeed() {
            @Override
            public SecondaryLevelSpec spec() {
                return spec;
            }

            @Override
            public void attach(SecondaryLevelSink sink) {
            }

            @Override
            public void updateFocus(ChunkPos center, int radius) {
            }

            @Override
            public void detach() {
            }
        };
    }
}
