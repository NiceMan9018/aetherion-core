package com.NiceMan9018.AetherionCore.aetherion_core.mixin.world;

import com.NiceMan9018.AetherionCore.aetherion_core.world.WorldContextManager;
import com.NiceMan9018.AetherionCore.aetherion_core.world.secondary.SecondaryLevelMarker;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.blaze3d.systems.RenderSystem;
import java.util.function.Supplier;
import javax.annotation.Nullable;
import net.minecraft.network.protocol.game.ClientboundCommandsPacket;
import com.llamalad7.mixinextras.sugar.Local;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.core.Holder;
import net.minecraft.resources.ResourceKey;
import net.minecraft.util.profiling.ProfilerFiller;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.dimension.DimensionType;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Fast dimension swap: when the player respawns into a dimension Aetherion already holds as a
 * secondary world (and its feed allows it), that level becomes the player's world instead of a new,
 * empty one, so its chunks are there from the first frame.
 */
@Mixin(ClientPacketListener.class)
public abstract class ClientPacketListenerMixin {
    /** The commands the server sent as the player walked into a world; taken in when somebody asks for them. */
    @Unique
    @Nullable
    private ClientboundCommandsPacket aetherion$commands;
    @Unique
    private boolean aetherion$unpacking;

    @Shadow
    public abstract void handleCommands(ClientboundCommandsPacket packet);

    /** The server sends all of them again with every change of dimension: milliseconds in just the frame that should not be late. */
    @WrapMethod(method = "handleCommands")
    private void aetherion$commandsLater(ClientboundCommandsPacket packet, Operation<Void> original) {
        if (RenderSystem.isOnRenderThread() && !aetherion$unpacking) {
            boolean later = WorldContextManager.get().justArrived();
            aetherion$commands = later ? packet : null;
            if (later) {
                return;
            }
        }
        original.call(packet);
    }

    @Inject(method = {"getCommands", "parseCommand"}, at = @At("HEAD"))
    private void aetherion$commandsNow(CallbackInfoReturnable<?> cir) {
        ClientboundCommandsPacket packet = aetherion$commands;
        if (packet != null && RenderSystem.isOnRenderThread()) {
            aetherion$commands = null;
            aetherion$unpacking = true;
            try {
                handleCommands(packet);
            } finally {
                aetherion$unpacking = false;
            }
        }
    }

    /** Minecart and bee sounds follow their entity's coordinates in the player's world, so not for a secondary one. */
    @Inject(method = "postAddEntitySoundInstance", at = @At("HEAD"), cancellable = true)
    private void aetherion$noFarEntitySound(Entity entity, CallbackInfo ci) {
        if (((SecondaryLevelMarker) entity.level()).aetherion$isSecondary()) {
            ci.cancel();
        }
    }

    @WrapOperation(
            method = "handleRespawn",
            at = @At(value = "NEW", target = "net/minecraft/client/multiplayer/ClientLevel"))
    private ClientLevel aetherion$reuseSecondary(ClientPacketListener listener, ClientLevel.ClientLevelData data,
                                                 ResourceKey<Level> dimension, Holder<DimensionType> type, int chunkRadius,
                                                 int simulationDistance, Supplier<ProfilerFiller> profiler,
                                                 LevelRenderer renderer, boolean debug, long seed,
                                                 Operation<ClientLevel> original) {
        ClientLevel promoted = WorldContextManager.get().promote(listener, dimension, type, chunkRadius, simulationDistance, renderer);
        return promoted != null ? promoted
                : original.call(listener, data, dimension, type, chunkRadius, simulationDistance, profiler, renderer, debug, seed);
    }

    /** No "Loading terrain" for a world that is already there. */
    @WrapOperation(
            method = "startWaitingForNewLevel(Lnet/minecraft/client/player/LocalPlayer;Lnet/minecraft/client/multiplayer/ClientLevel;Lnet/minecraft/client/gui/screens/ReceivingLevelScreen$Reason;Lnet/minecraft/resources/ResourceKey;Lnet/minecraft/resources/ResourceKey;)V",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/client/Minecraft;setScreen(Lnet/minecraft/client/gui/screens/Screen;)V"))
    private void aetherion$noLoadingScreen(Minecraft minecraft, Screen screen, Operation<Void> original, @Local(argsOnly = true) ClientLevel level) {
        if (!WorldContextManager.get().arriving(level)) {
            original.call(minecraft, screen);
        }
    }

    @Inject(method = "handleRespawn", at = @At("TAIL"))
    private void aetherion$arrived(CallbackInfo ci) {
        WorldContextManager.get().arrived();
    }
}
