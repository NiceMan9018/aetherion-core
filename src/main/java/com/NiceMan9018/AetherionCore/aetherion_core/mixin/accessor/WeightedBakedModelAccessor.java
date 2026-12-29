package com.NiceMan9018.AetherionCore.aetherion_core.mixin.accessor;

import java.util.List;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.client.resources.model.WeightedBakedModel;
import net.minecraft.util.random.WeightedEntry;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** The models a weighted one picks from. */
@Mixin(WeightedBakedModel.class)
public interface WeightedBakedModelAccessor {
    @Accessor("list")
    List<WeightedEntry.Wrapper<BakedModel>> aetherion$models();
}
