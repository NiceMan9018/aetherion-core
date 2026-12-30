package com.NiceMan9018.AetherionCore.aetherion_core.mixin.render;

import com.NiceMan9018.AetherionCore.aetherion_core.sight.SightCulling;
import com.NiceMan9018.AetherionCore.aetherion_core.sight.SightTarget;
import net.minecraft.world.level.block.entity.BlockEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;

/** Remembers whether walls hide it: see {@link SightCulling}. */
@Mixin(BlockEntity.class)
public abstract class BlockEntitySightMixin implements SightTarget {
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
