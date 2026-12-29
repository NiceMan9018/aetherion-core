package com.NiceMan9018.AetherionCore.aetherion_core.mixin.world;

import com.NiceMan9018.AetherionCore.aetherion_core.world.secondary.SecondaryLevelFactory;
import com.NiceMan9018.AetherionCore.aetherion_core.world.secondary.SecondaryLevelMarker;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.client.multiplayer.ClientLevel;
import net.neoforged.bus.api.Event;
import net.neoforged.bus.api.IEventBus;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Isolates secondary levels from global systems:
 * <ul>
 *   <li>no {@code LevelEvent.Load} when one is constructed (minimaps and world-tracking mods never see it);</li>
 *   <li>no sounds — they would play at B's coordinates in A's world and fire {@code PlayLevelSoundEvent};</li>
 *   <li>block-break and firework particles, which go straight to the particle engine, go into B's own set.</li>
 * </ul>
 * For the player's own level every hook is a single field read.
 */
@Mixin(ClientLevel.class)
public abstract class ClientLevelMixin implements SecondaryLevelMarker {
    @Unique
    private boolean aetherion$secondary;

    @Override
    public boolean aetherion$isSecondary() {
        return aetherion$secondary;
    }

    @Override
    public void aetherion$setSecondary(boolean secondary) {
        aetherion$secondary = secondary;
    }

    @WrapOperation(
            method = "<init>",
            at = @At(value = "INVOKE",
                    target = "Lnet/neoforged/bus/api/IEventBus;post(Lnet/neoforged/bus/api/Event;)Lnet/neoforged/bus/api/Event;"))
    private Event aetherion$suppressLevelLoad(IEventBus bus, Event event, Operation<Event> original) {
        if (SecondaryLevelFactory.isConstructing()) {
            aetherion$secondary = true;
            return event;
        }
        return original.call(bus, event);
    }

    @Inject(method = "<init>", at = @At("RETURN"))
    private void aetherion$markSecondary(CallbackInfo ci) {
        if (SecondaryLevelFactory.isConstructing()) {
            aetherion$secondary = true;
        }
    }

    @Inject(
            method = {
                    "playSeededSound(Lnet/minecraft/world/entity/player/Player;DDDLnet/minecraft/core/Holder;Lnet/minecraft/sounds/SoundSource;FFJ)V",
                    "playSeededSound(Lnet/minecraft/world/entity/player/Player;Lnet/minecraft/world/entity/Entity;Lnet/minecraft/core/Holder;Lnet/minecraft/sounds/SoundSource;FFJ)V",
                    "playLocalSound(Lnet/minecraft/world/entity/Entity;Lnet/minecraft/sounds/SoundEvent;Lnet/minecraft/sounds/SoundSource;FF)V",
                    "playLocalSound(DDDLnet/minecraft/sounds/SoundEvent;Lnet/minecraft/sounds/SoundSource;FFZ)V"
            },
            at = @At("HEAD"),
            cancellable = true)
    private void aetherion$silenceSecondary(CallbackInfo ci) {
        if (aetherion$secondary) {
            ci.cancel();
        }
    }

    /** Fireworks go into the particle engine past the level renderer. */
    @com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod(method = "createFireworks")
    private void aetherion$ownFireworks(double x, double y, double z, double xSpeed, double ySpeed, double zSpeed,
                                        java.util.List<net.minecraft.world.item.component.FireworkExplosion> explosions, Operation<Void> original) {
        aetherion$intoOwnSet(() -> original.call(x, y, z, xSpeed, ySpeed, zSpeed, explosions));
    }

    /** So do the pieces of a broken block. */
    @com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod(method = "addDestroyBlockEffect")
    private void aetherion$ownPieces(net.minecraft.core.BlockPos pos, net.minecraft.world.level.block.state.BlockState state,
                                     Operation<Void> original) {
        aetherion$intoOwnSet(() -> original.call(pos, state));
    }

    @Unique
    private void aetherion$intoOwnSet(Runnable work) {
        if (!aetherion$secondary) {
            work.run();
            return;
        }
        for (var context : com.NiceMan9018.AetherionCore.aetherion_core.world.WorldContextManager.get().secondaries()) {
            if ((Object) context.level() == this) {
                context.detachedRenderer().particles().add(work);
                return;
            }
        }
    }

    /** IP.2: a pack without {@code oldLighting} gets faces without vanilla's directional shade (as Iris). */
    @org.spongepowered.asm.mixin.injection.ModifyVariable(method = "getShade(Lnet/minecraft/core/Direction;Z)F",
            at = @At("HEAD"), argsOnly = true)
    private boolean aetherion$directionalShade(boolean shade) {
        return shade && com.NiceMan9018.AetherionCore.aetherion_core.shader.TerrainLighting.directionalShading();
    }

    /** The same for NeoForge's normal-based form (its quad lighter). */
    @org.spongepowered.asm.mixin.injection.ModifyVariable(method = "getShade(FFFZ)F", at = @At("HEAD"), argsOnly = true)
    private boolean aetherion$directionalShadeNormal(boolean shade) {
        return shade && com.NiceMan9018.AetherionCore.aetherion_core.shader.TerrainLighting.directionalShading();
    }

    /** The server sends the entities of a promoted world again: those already here go on as they are. */
    @org.spongepowered.asm.mixin.injection.Inject(method = "addEntity", at = @org.spongepowered.asm.mixin.injection.At("HEAD"), cancellable = true)
    private void aetherion$keepStreamed(net.minecraft.world.entity.Entity entity, org.spongepowered.asm.mixin.injection.callback.CallbackInfo ci) {
        if (com.NiceMan9018.AetherionCore.aetherion_core.world.WorldContextManager.get().keepStreamed((net.minecraft.client.multiplayer.ClientLevel) (Object) this, entity)) {
            ci.cancel();
        }
    }
}
