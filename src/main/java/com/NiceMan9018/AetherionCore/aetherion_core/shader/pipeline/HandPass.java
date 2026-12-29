package com.NiceMan9018.AetherionCore.aetherion_core.shader.pipeline;

import it.unimi.dsi.fastutil.booleans.BooleanConsumer;
import com.NiceMan9018.AetherionCore.aetherion_core.mixin.accessor.GameRendererInvoker;
import com.NiceMan9018.AetherionCore.aetherion_core.shader.geometry.RenderPhase;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexSorting;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.ItemBlockRenderTypes;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.GameType;
import org.joml.Matrix4f;
import org.joml.Matrix4fStack;

/**
 * The first-person hand inside a shader pack's pipeline (Phase 4c.2), as OptiFine packs expect:
 * hands holding nothing translucent through {@code gbuffers_hand} after the opaque world (stage
 * {@code HAND_SOLID}, before {@code depthtex1} is copied and {@code deferred} runs), a hand holding
 * a translucent block through {@code gbuffers_hand_water} after the translucents (stage
 * {@code HAND_TRANSLUCENT}, before {@code composite}). Its projection's depth is scaled by
 * {@code MC_HAND_DEPTH} around the middle, so it lies in front of the world and packs tell it by
 * depth (about 0.44–0.56). {@code depthtex2} is copied before it. Vanilla's own hand draw after
 * the level is then skipped. Render thread.
 */
public final class HandPass {
    public static final float HAND_DEPTH = 0.125F;

    /** -1 outside a pass, 0 solid, 1 translucent. */
    private static int pass = -1;
    private static long drawnFrame = -1;
    private static long frame;
    private static final GroupedBuffers handBuffers = new GroupedBuffers();
    private static MultiBufferSource.BufferSource buffers;

    /** Self-test: whether a glint render type has been drawn by the hand pass (its buffer still held). */
    public static boolean drewGlint() {
        return handBuffers.keySet().stream().anyMatch(GroupedBuffers::isGlint);
    }

    private HandPass() {
    }

    static void beginFrame() {
        frame++;
    }

    /** A pack drew the hand this frame: vanilla's is skipped. */
    public static boolean drewThisFrame() {
        return drawnFrame == frame;
    }

    /** Whether a hand holding {@code stack} is drawn now (true outside a pack hand pass). */
    public static boolean drawsHand(ItemStack stack) {
        return pass < 0 || (isTranslucent(stack) ? 1 : 0) == pass;
    }

    static boolean isTranslucent(ItemStack stack) {
        return stack.getItem() instanceof BlockItem block
                && ItemBlockRenderTypes.getChunkRenderType(block.getBlock().defaultBlockState()) == RenderType.translucent();
    }

    /** Vanilla's conditions for drawing the hand at all. */
    static boolean visible(Minecraft minecraft) {
        GameRendererInvoker invoker = (GameRendererInvoker) minecraft.gameRenderer;
        return invoker.aetherion$renderHand() && !invoker.aetherion$panoramicMode()
                && minecraft.player != null && minecraft.gameMode != null
                && minecraft.options.getCameraType().isFirstPerson() && !minecraft.options.hideGui
                && !(minecraft.getCameraEntity() instanceof LivingEntity living && living.isSleeping())
                && minecraft.gameMode.getPlayerMode() != GameType.SPECTATOR;
    }

    /**
     * Draws the hands of one pass with the pack's programs. Routing is switched on for it, since
     * pipeline steps run with it off.
     *
     * @param viewRotation the camera rotation the level is drawn with: vanilla's {@code renderItemInHand}
     *                     gets it (under the name {@code projectionMatrix}) and cancels it with the pose
     */
    static void draw(boolean translucent, Matrix4f viewRotation) {
        boolean wasRouting = PackPipelines.routing;
        draw(translucent, viewRotation, on -> PackPipelines.routing = on || wasRouting);
    }

    /** @param routing told to send draws to the pack, and when that is over */
    public static void draw(boolean translucent, Matrix4f viewRotation, BooleanConsumer routing) {
        Minecraft minecraft = Minecraft.getInstance();
        if (!visible(minecraft)) {
            return;
        }
        GameRenderer gameRenderer = minecraft.gameRenderer;
        GameRendererInvoker invoker = (GameRendererInvoker) gameRenderer;
        Camera camera = gameRenderer.getMainCamera();
        float partialTick = camera.getPartialTickTime();

        Matrix4f savedProjection = new Matrix4f(RenderSystem.getProjectionMatrix());
        VertexSorting savedSorting = RenderSystem.getVertexSorting();
        Matrix4f handProjection = new Matrix4f().scaling(1.0F, 1.0F, HAND_DEPTH)
                .mul(gameRenderer.getProjectionMatrix(invoker.aetherion$getFov(camera, partialTick, false)));
        RenderSystem.setProjectionMatrix(handProjection, VertexSorting.DISTANCE_TO_ORIGIN);
        // As vanilla's renderItemInHand: the model-view is the camera rotation, undone by the pose.
        PoseStack pose = new PoseStack();
        pose.mulPose(viewRotation.invert(new Matrix4f()));
        Matrix4fStack modelView = RenderSystem.getModelViewStack();
        modelView.pushMatrix().identity().mul(viewRotation);
        RenderSystem.applyModelViewMatrix();
        invoker.aetherion$bobHurt(pose, partialTick);
        if (minecraft.options.bobView().get()) {
            invoker.aetherion$bobView(pose, partialTick);
        }

        RenderPhase phase = RenderPhase.current();
        RenderPhase.set(translucent ? RenderPhase.HAND_TRANSLUCENT : RenderPhase.HAND_SOLID);
        routing.accept(true);
        pass = translucent ? 1 : 0;
        RenderSystem.enableDepthTest();
        RenderSystem.depthMask(true);
        try {
            gameRenderer.lightTexture().turnOnLightLayer();
            if (buffers == null) {
                // Its own: the shared buffer source may still hold the world's pending draws here.
                // A buffer per render type: an enchanted item asks for its glint and itself at once, and vanilla's
                // single shared buffer ends the first when the second is asked for ("Not building!").
                buffers = MultiBufferSource.immediateWithBuffers(handBuffers, new ByteBufferBuilder(256 * 1024));
            }
            gameRenderer.itemInHandRenderer.renderHandsWithItems(partialTick, pose, buffers, minecraft.player,
                    minecraft.getEntityRenderDispatcher().getPackedLightCoords(minecraft.player, partialTick));
            gameRenderer.lightTexture().turnOffLightLayer();
            drawnFrame = frame;
            handBuffers.endFrame();
        } finally {
            pass = -1;
            routing.accept(false);
            RenderPhase.set(phase);
            modelView.popMatrix();
            RenderSystem.applyModelViewMatrix();
            RenderSystem.setProjectionMatrix(savedProjection, savedSorting);
        }
    }
}
