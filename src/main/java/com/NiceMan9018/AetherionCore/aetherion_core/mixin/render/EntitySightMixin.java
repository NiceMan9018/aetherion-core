package com.NiceMan9018.AetherionCore.aetherion_core.mixin.render;

import com.NiceMan9018.AetherionCore.aetherion_core.sight.SightCulling;
import com.NiceMan9018.AetherionCore.aetherion_core.sight.SightTarget;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;

/** Remembers whether walls hide it: see {@link SightCulling}. */
@Mixin(Entity.class)
public abstract class EntitySightMixin implements SightTarget {
    @Unique
    private SightCulling.State aetherion$sight;

    @Override
    public SightCulling.State aetherion$sight() {
        return aetherion$sight;
    }

    @Override
    public void aetherion$setSight(SightCulling.State state) {
        aetherion$sight = state;
    }
}
