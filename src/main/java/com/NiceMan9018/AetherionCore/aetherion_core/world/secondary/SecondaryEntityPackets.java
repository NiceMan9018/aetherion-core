package com.NiceMan9018.AetherionCore.aetherion_core.world.secondary;

import com.NiceMan9018.AetherionCore.aetherion_core.portal.WorldParticles;
import com.NiceMan9018.AetherionCore.aetherion_core.world.RenderWorldContext;
import com.NiceMan9018.AetherionCore.aetherion_core.world.WorldContextManager;
import javax.annotation.Nullable;
import com.NiceMan9018.AetherionCore.aetherion_core.mixin.accessor.ClientPacketListenerAccessor;
import com.NiceMan9018.AetherionCore.aetherion_core.world.ContextScope;
import com.mojang.logging.LogUtils;
import io.netty.buffer.Unpooled;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.common.ClientboundCustomPayloadPacket;
import net.minecraft.network.protocol.game.*;
import net.neoforged.neoforge.entity.IEntityWithComplexSpawn;
import net.neoforged.neoforge.network.payload.AdvancedAddEntityPayload;
import org.slf4j.Logger;

/**
 * Applies vanilla's own entity packets to a secondary level, by letting the player's packet listener
 * handle them while its level (and {@code Minecraft.level}) is the secondary one. Entities there move,
 * animate and carry equipment as vanilla's do, and modded entities need nothing special.
 *
 * <p>Only packets about entities are accepted, and of those not the ones whose handler plays a sound
 * or adds a particle directly to the player's world. Render thread only.
 */
final class SecondaryEntityPackets {
    private static final Logger LOGGER = LogUtils.getLogger();
    /** Entity events whose handler goes straight to the sound manager. */
    private static final byte GUARDIAN_ATTACK = 21, SNIFFER_DIGGING = 63;

    private SecondaryEntityPackets() {
    }

    /** @return false when the packet is not one a secondary level takes */
    static boolean apply(ClientLevel level, Packet<? super ClientGamePacketListener> packet) {
        ClientPacketListener listener = Minecraft.getInstance().getConnection();
        if (listener == null || !accepts(level, packet)) {
            return false;
        }
        ClientLevel previous = listener.getLevel();
        ClientPacketListenerAccessor access = (ClientPacketListenerAccessor) listener;
        access.aetherion$setLevel(level);
        try (ContextScope ignored = ContextScope.enter(level)) {
            if (packet instanceof ClientboundCustomPayloadPacket custom) {
                readSpawnData(level, listener, (AdvancedAddEntityPayload) custom.payload());
            } else if (particles(level) instanceof WorldParticles particles) {
                particles.with(() -> packet.handle(listener)); // some handlers go straight to the particle engine
            } else {
                packet.handle(listener);
            }
        } catch (RuntimeException e) {
            // One bad entity must not take the whole view down.
            LOGGER.warn("Entity packet {} for {} failed", packet.type(), level.dimension().location(), e);
        } finally {
            access.aetherion$setLevel(previous);
        }
        return true;
    }

    @Nullable
    private static WorldParticles particles(ClientLevel level) {
        for (RenderWorldContext context : WorldContextManager.get().secondaries()) {
            if (context.level() == level) {
                WorldParticles particles = context.detachedRenderer().particles();
                return particles == null || particles.failed() ? null : particles;
            }
        }
        return null;
    }

    private static boolean accepts(ClientLevel level, Packet<?> packet) {
        if (packet instanceof ClientboundEntityEventPacket event) {
            byte id = event.getEventId();
            return id != GUARDIAN_ATTACK && id != SNIFFER_DIGGING;
        }
        if (packet instanceof ClientboundLevelEventPacket event) {
            return !event.isGlobalEvent();
        }
        if (packet instanceof ClientboundExplodePacket explosion) { // this handler also pushes the player
            return explosion.getKnockbackX() == 0.0F && explosion.getKnockbackY() == 0.0F && explosion.getKnockbackZ() == 0.0F;
        }
        if (packet instanceof ClientboundCustomPayloadPacket custom) {
            return custom.payload() instanceof AdvancedAddEntityPayload;
        }
        return packet instanceof ClientboundLevelParticlesPacket
                || packet instanceof ClientboundBlockEventPacket
                || packet instanceof ClientboundBlockDestructionPacket
                || packet instanceof ClientboundAnimatePacket
                || packet instanceof ClientboundAddEntityPacket
                || packet instanceof ClientboundAddExperienceOrbPacket
                || packet instanceof ClientboundRemoveEntitiesPacket
                || packet instanceof ClientboundSetEntityDataPacket
                || packet instanceof ClientboundMoveEntityPacket
                || packet instanceof ClientboundTeleportEntityPacket
                || packet instanceof ClientboundRotateHeadPacket
                || packet instanceof ClientboundSetEntityMotionPacket
                || packet instanceof ClientboundProjectilePowerPacket
                || packet instanceof ClientboundSetEquipmentPacket
                || packet instanceof ClientboundSetPassengersPacket
                || packet instanceof ClientboundSetEntityLinkPacket
                || packet instanceof ClientboundUpdateAttributesPacket
                || packet instanceof ClientboundHurtAnimationPacket
                || packet instanceof ClientboundDamageEventPacket;
    }

    /** NeoForge's extra spawn data; its own handler looks the entity up in the player's level. */
    private static void readSpawnData(ClientLevel level, ClientPacketListener listener, AdvancedAddEntityPayload payload) {
        if (level.getEntity(payload.entityId()) instanceof IEntityWithComplexSpawn entity) {
            RegistryFriendlyByteBuf buf = new RegistryFriendlyByteBuf(Unpooled.wrappedBuffer(payload.customPayload()),
                    level.registryAccess(), listener.getConnectionType());
            try {
                entity.readSpawnData(buf);
            } finally {
                buf.release();
            }
        }
    }
}
