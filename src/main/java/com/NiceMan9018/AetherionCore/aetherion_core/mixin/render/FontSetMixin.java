package com.NiceMan9018.AetherionCore.aetherion_core.mixin.render;

import com.NiceMan9018.AetherionCore.aetherion_core.gpu.vertex.SignTextMesh;
import net.minecraft.client.gui.font.FontSet;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Letters get new places in new textures: what was recorded with the old ones is void ({@link SignTextMesh}). */
@Mixin(FontSet.class)
public abstract class FontSetMixin {
    @Inject(method = "closeTextures", at = @At("HEAD"))
    private void aetherion$fontsChanged(CallbackInfo ci) {
        SignTextMesh.fontsChanged();
    }
}
