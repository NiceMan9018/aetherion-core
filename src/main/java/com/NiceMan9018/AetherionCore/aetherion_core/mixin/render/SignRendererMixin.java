package com.NiceMan9018.AetherionCore.aetherion_core.mixin.render;

import com.NiceMan9018.AetherionCore.aetherion_core.AetherionConfig;
import com.NiceMan9018.AetherionCore.aetherion_core.gpu.vertex.FastQuadWriter;
import com.NiceMan9018.AetherionCore.aetherion_core.gpu.vertex.SignTextMesh;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.blockentity.HangingSignRenderer;
import net.minecraft.client.renderer.blockentity.SignRenderer;
import net.minecraft.core.BlockPos;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.world.level.block.entity.SignText;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Text on signs: the side facing away from the main view is left out (the board hides it), and the letters of the
 * other are written from a recording ({@link SignTextMesh}). Only for the game's own two renderers.
 */
@Mixin(SignRenderer.class)
public abstract class SignRendererMixin {
    @Unique
    private boolean aetherion$recording;

    @Shadow
    abstract Vec3 getTextOffset();

    @Shadow
    static boolean isOutlineVisible(BlockPos pos, int textColor) {
        throw new AssertionError();
    }

    @Shadow
    abstract void renderSignText(BlockPos pos, SignText text, PoseStack poseStack, MultiBufferSource buffer, int packedLight,
                                 int lineHeight, int maxWidth, boolean isFrontText);

    @Inject(method = "renderSignText", at = @At("HEAD"), cancellable = true)
    private void aetherion$text(BlockPos pos, SignText text, PoseStack poseStack, MultiBufferSource buffer, int packedLight,
                                int lineHeight, int maxWidth, boolean front, CallbackInfo ci) {
        Class<?> type = getClass();
        if (aetherion$recording || type != (Class<?>) SignRenderer.class && type != (Class<?>) HangingSignRenderer.class) {
            return;
        }
        if (FastQuadWriter.mainView && AetherionConfig.decorationCulling) {
            Vec3 at = getTextOffset();
            if (SignTextMesh.facesAway(poseStack.last().pose(), (float) at.x, (float) at.y, (float) at.z, front ? 1.0F : -1.0F)) {
                SignTextMesh.sidesLeftOut++;
                ci.cancel();
                return;
            }
        }
        if (!AetherionConfig.signTextCache) {
            return;
        }
        boolean glowing = text.hasGlowingText();
        boolean filtered = Minecraft.getInstance().isTextFilteringEnabled();
        SignTextMesh.Key key = new SignTextMesh.Key(this, front, glowing && isOutlineVisible(pos, text.getColor().getTextColor()),
                filtered, lineHeight, maxWidth, SignTextMesh.fonts());
        SignTextMesh.Holder holder = (SignTextMesh.Holder) text;
        SignTextMesh mesh = holder.aetherion$mesh();
        if (mesh == null || !mesh.fits(key)) {
            SignTextMesh.Recorder recorder = new SignTextMesh.Recorder();
            aetherion$recording = true;
            try {
                renderSignText(pos, text, new PoseStack(), recorder, packedLight, lineHeight, maxWidth, front);
            } finally {
                aetherion$recording = false;
            }
            mesh = SignTextMesh.of(key, aetherion$still(text, filtered), recorder);
            holder.aetherion$setMesh(mesh);
        }
        if (mesh.still()) {
            mesh.draw(poseStack.last(), buffer, glowing ? LightTexture.FULL_BRIGHT : packedLight);
            ci.cancel();
        }
    }

    /** No obfuscated letters, which change every frame. The lines are ready: the text was just drawn with them. */
    @Unique
    private static boolean aetherion$still(SignText text, boolean filtered) {
        for (FormattedCharSequence line : text.getRenderMessages(filtered, component -> component.getVisualOrderText())) {
            if (!line.accept((index, style, letter) -> !style.isObfuscated())) {
                return false;
            }
        }
        return true;
    }
}
