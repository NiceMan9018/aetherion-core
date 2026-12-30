package com.NiceMan9018.AetherionCore.aetherion_core.mixin.render;

import com.NiceMan9018.AetherionCore.aetherion_core.gpu.vertex.SignTextMesh;
import net.minecraft.world.level.block.entity.SignText;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;

/** A sign's text never changes (a new text is a new object), so its recorded letters stay with it ({@link SignTextMesh}). */
@Mixin(SignText.class)
public abstract class SignTextMixin implements SignTextMesh.Holder {
    @Unique
    private SignTextMesh aetherion$mesh;

    @Override
    public SignTextMesh aetherion$mesh() {
        return aetherion$mesh;
    }

    @Override
    public void aetherion$setMesh(SignTextMesh mesh) {
        aetherion$mesh = mesh;
    }
}
