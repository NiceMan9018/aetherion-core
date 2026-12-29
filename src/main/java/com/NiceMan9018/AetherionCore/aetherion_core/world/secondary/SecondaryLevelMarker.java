package com.NiceMan9018.AetherionCore.aetherion_core.world.secondary;

import net.minecraft.client.multiplayer.ClientLevel;

/** Mixed into {@link ClientLevel}: tells a secondary level apart from the player's world in O(1). */
public interface SecondaryLevelMarker {
    boolean aetherion$isSecondary();

    void aetherion$setSecondary(boolean secondary);

    static boolean isSecondary(ClientLevel level) {
        return ((SecondaryLevelMarker) level).aetherion$isSecondary();
    }
}
