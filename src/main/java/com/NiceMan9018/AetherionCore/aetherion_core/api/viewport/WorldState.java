package com.NiceMan9018.AetherionCore.aetherion_core.api.viewport;

/**
 * Time and weather of the target dimension, as the server knows it.
 *
 * @param dayTime negative while the sun stands still, as in the game's own packet
 *                ({@link net.minecraft.network.protocol.game.ClientboundSetTimePacket}): otherwise it moves on by itself
 */
public record WorldState(long gameTime, long dayTime, float rainLevel, float thunderLevel) {
}
