package com.NiceMan9018.AetherionCore.aetherion_core.mixin.render;

import com.NiceMan9018.AetherionCore.aetherion_core.compat.DriverMessages;
import com.llamalad7.mixinextras.injector.v2.WrapWithCondition;
import com.llamalad7.mixinextras.sugar.Local;
import com.mojang.blaze3d.platform.GlDebug;
import org.slf4j.Logger;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** The driver's messages are counted, and written out only the first few times ({@link DriverMessages}). */
@Mixin(GlDebug.class)
public abstract class GlDebugMixin {
    @WrapWithCondition(method = "printDebugLog", at = @At(value = "INVOKE",
            target = "Lorg/slf4j/Logger;info(Ljava/lang/String;Ljava/lang/Object;)V", remap = false), require = 0)
    private static boolean aetherion$count(Logger logger, String format, Object entry, @Local(argsOnly = true, ordinal = 1) int type,
            @Local(argsOnly = true, ordinal = 2) int id, @Local String message) {
        return DriverMessages.received(type, id, message);
    }
}
