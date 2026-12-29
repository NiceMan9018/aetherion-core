package com.NiceMan9018.AetherionCore.aetherion_core.mixin.world;

import com.NiceMan9018.AetherionCore.aetherion_core.api.event.SecondaryLevelEvent;
import com.NiceMan9018.AetherionCore.aetherion_core.world.secondary.SecondaryLevelMarker;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.client.multiplayer.ClientChunkCache;
import net.minecraft.client.multiplayer.ClientLevel;
import net.neoforged.bus.api.Event;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.event.level.ChunkEvent;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;

/**
 * NeoForge posts {@code ChunkEvent.Load/Unload} from the client chunk cache. For a secondary
 * level those would tell minimaps and chunk-tracking mods about chunks of a world the player
 * isn't in, so they are re-posted as {@link SecondaryLevelEvent} instead.
 */
@Mixin(ClientChunkCache.class)
public abstract class ClientChunkCacheMixin {
    @Shadow
    @Final
    ClientLevel level;

    @WrapOperation(
            method = {"replaceWithPacketData", "drop"},
            at = @At(value = "INVOKE",
                    target = "Lnet/neoforged/bus/api/IEventBus;post(Lnet/neoforged/bus/api/Event;)Lnet/neoforged/bus/api/Event;"))
    private Event aetherion$routeChunkEvents(IEventBus bus, Event event, Operation<Event> original) {
        if (!SecondaryLevelMarker.isSecondary(level)) {
            return original.call(bus, event);
        }
        if (event instanceof ChunkEvent.Load load) {
            bus.post(new SecondaryLevelEvent.ChunkLoad(level, load.getChunk()));
        } else if (event instanceof ChunkEvent.Unload unload) {
            bus.post(new SecondaryLevelEvent.ChunkUnload(level, unload.getChunk()));
        }
        return event;
    }
}
