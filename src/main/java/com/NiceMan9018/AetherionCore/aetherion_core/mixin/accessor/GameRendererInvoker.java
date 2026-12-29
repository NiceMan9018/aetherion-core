package com.NiceMan9018.AetherionCore.aetherion_core.mixin.accessor;

import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.Camera;
import net.minecraft.client.renderer.GameRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;
import org.spongepowered.asm.mixin.gen.Invoker;

/** The pieces of {@code renderItemInHand} the shader pack hand pass repeats (Phase 4c.2). */
@Mixin(GameRenderer.class)
public interface GameRendererInvoker {
    @Invoker("getFov")
    double aetherion$getFov(Camera camera, float partialTick, boolean useFovSetting);

    @Invoker("bobHurt")
    void aetherion$bobHurt(PoseStack poseStack, float partialTick);

    @Invoker("bobView")
    void aetherion$bobView(PoseStack poseStack, float partialTick);

    @Accessor("renderHand")
    boolean aetherion$renderHand();

    @Accessor("panoramicMode")
    boolean aetherion$panoramicMode();
}
