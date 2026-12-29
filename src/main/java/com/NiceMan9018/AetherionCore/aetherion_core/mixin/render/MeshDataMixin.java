package com.NiceMan9018.AetherionCore.aetherion_core.mixin.render;

import com.NiceMan9018.AetherionCore.aetherion_core.shader.geometry.DrawIdRuns;
import com.mojang.blaze3d.vertex.MeshData;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;

/** Phase 7.3: the draw ids a mesh's builder recorded, until it is drawn. */
@Mixin(MeshData.class)
public abstract class MeshDataMixin implements DrawIdRuns.Holder {
    @Unique
    private DrawIdRuns aetherion$runs;

    @Override
    public DrawIdRuns aetherion$drawIdRuns() {
        return aetherion$runs;
    }

    @Override
    public void aetherion$setDrawIdRuns(DrawIdRuns runs) {
        aetherion$runs = runs;
    }
}
