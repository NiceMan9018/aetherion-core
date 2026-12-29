package com.NiceMan9018.AetherionCore.aetherion_core.shader;

import com.NiceMan9018.AetherionCore.aetherion_core.shader.pack.PackProperties;
import java.util.Locale;

/**
 * Where particles are drawn in the frame (IP.5), with Iris's rules. Vanilla (NeoForge) has two passes:
 * opaque particles before the translucent terrain, the rest after it; a pack's {@code deferred}
 * programs run between the opaque particles and that terrain.
 * <ul>
 *   <li>{@code particles.ordering = before | mixed | after} decides;</li>
 *   <li>else a pack that sets {@code separateEntityDraws} gets {@link #MIXED};</li>
 *   <li>else {@code particles.before.deferred = true} gives {@link #BEFORE};</li>
 *   <li>else {@link #AFTER} for a pack with {@code deferred} programs, {@link #MIXED} without.</li>
 * </ul>
 */
public enum ParticleOrdering {
    /** Every particle before {@code deferred} and the translucent terrain. */
    BEFORE,
    /** Vanilla's two passes. */
    MIXED,
    /** Every particle after the translucent terrain. */
    AFTER;

    public static ParticleOrdering of(PackProperties properties, boolean hasDeferred) {
        String value = properties.get("particles.ordering");
        if (value != null) {
            for (ParticleOrdering ordering : values()) {
                if (ordering.name().equals(value.strip().toUpperCase(Locale.ROOT))) {
                    return ordering;
                }
            }
        }
        if (properties.get("separateEntityDraws") != null) {
            return MIXED;
        }
        if (properties.getBoolean("particles.before.deferred", false)) {
            return BEFORE;
        }
        return hasDeferred ? AFTER : MIXED;
    }
}
