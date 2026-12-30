package com.NiceMan9018.AetherionCore.aetherion_core.sight;

import org.jetbrains.annotations.Nullable;

/** An entity or block entity, which keeps what is known of it (mixins; render thread only). */
public interface SightTarget {
    @Nullable
    SightCulling.State aetherion$sight();

    void aetherion$setSight(SightCulling.State state);
}
