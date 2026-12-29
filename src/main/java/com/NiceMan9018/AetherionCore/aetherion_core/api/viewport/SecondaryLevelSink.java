package com.NiceMan9018.AetherionCore.aetherion_core.api.viewport;

import net.minecraft.core.BlockPos;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.network.protocol.game.ClientboundLevelChunkPacketData;
import net.minecraft.network.protocol.game.ClientboundLightUpdatePacketData;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Where a {@link SecondaryLevelFeed} delivers data. <b>Every method is safe to call from any
 * thread</b> (network, server or render): calls are queued and applied on the render thread,
 * in order, the same way vanilla applies packets.
 *
 * <p>The payload types are vanilla's own packet data, so a networked feed can send exactly what
 * the server would put in {@code ClientboundLevelChunkWithLightPacket} and friends.
 */
public interface SecondaryLevelSink {

    void acceptChunk(int chunkX, int chunkZ, ClientboundLevelChunkPacketData chunk, ClientboundLightUpdatePacketData light);

    void unloadChunk(int chunkX, int chunkZ);

    void updateLight(int chunkX, int chunkZ, ClientboundLightUpdatePacketData light);

    void updateBlock(BlockPos pos, BlockState state);

    void updateBlockEntity(ClientboundBlockEntityDataPacket packet);

    void updateWorldState(WorldState state);

    /**
     * One of vanilla's entity packets (add, remove, move, data, equipment, ...) for an entity of this
     * world, as the server's entity tracker sends it to players there. Bundles must be split up. Also the
     * effects it sends to players near them: level and block events, particles, explosions (without a push) and the
     * progress of block breaking; they are shown without their sounds. Others are ignored. Drawn by viewports with {@link ViewportDescriptor.Flag#ENTITIES}.
     */
    void acceptEntityPacket(Packet<? super ClientGamePacketListener> packet);
}
