package com.NiceMan9018.AetherionCore.aetherion_core.debug;

import com.NiceMan9018.AetherionCore.aetherion_core.api.viewport.SecondaryLevelFeed;
import com.NiceMan9018.AetherionCore.aetherion_core.api.viewport.SecondaryLevelSink;
import com.NiceMan9018.AetherionCore.aetherion_core.api.viewport.SecondaryLevelSpec;
import com.NiceMan9018.AetherionCore.aetherion_core.api.viewport.WorldState;
import it.unimi.dsi.fastutil.longs.LongIterator;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import net.minecraft.client.Minecraft;
import net.minecraft.client.server.IntegratedServer;
import net.minecraft.network.protocol.game.ClientboundLevelChunkWithLightPacket;
import net.minecraft.network.protocol.game.ClientboundSetTimePacket;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.biome.BiomeManager;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.dimension.DimensionType;

/**
 * <b>Development only.</b> Feeds a secondary world from the integrated (singleplayer) server by
 * building the same packet data the server would send. It lets the secondary-world pipeline be
 * exercised without a companion mod; it cannot work in multiplayer, where a real feed (e.g.
 * transitional_gateways' networked one) is required.
 *
 * <p>Chunks are read and serialised on the server thread, then handed to the sink, which queues
 * them for the render thread: the same thread hand-off a networked feed has. The world is a
 * snapshot: block changes after a chunk is sent are not re-sent.
 */
public final class IntegratedServerDebugFeed implements SecondaryLevelFeed {
    private final IntegratedServer server;
    private final ResourceKey<Level> dimension;
    private final SecondaryLevelSpec spec;
    private volatile SecondaryLevelSink sink;
    /** Chunks already sent. Server thread only. */
    private final LongOpenHashSet sent = new LongOpenHashSet();
    private int ticks;

    private IntegratedServerDebugFeed(IntegratedServer server, ResourceKey<Level> dimension, SecondaryLevelSpec spec) {
        this.server = server;
        this.dimension = dimension;
        this.spec = spec;
    }

    public static IntegratedServerDebugFeed create(Minecraft minecraft, ResourceKey<Level> dimension) {
        IntegratedServer server = minecraft.getSingleplayerServer();
        if (server == null) {
            throw new IllegalStateException("The debug feed needs a singleplayer world");
        }
        ServerLevel level = server.getLevel(dimension);
        if (level == null) {
            throw new IllegalArgumentException("No such dimension: " + dimension.location());
        }
        ResourceKey<DimensionType> type = level.dimensionTypeRegistration().unwrapKey()
                .orElseThrow(() -> new IllegalArgumentException("Dimension type of " + dimension.location() + " is not registered"));
        SecondaryLevelSpec spec = new SecondaryLevelSpec(type, BiomeManager.obfuscateSeed(level.getSeed()), level.isFlat());
        return new IntegratedServerDebugFeed(server, dimension, spec);
    }

    @Override
    public SecondaryLevelSpec spec() {
        return spec;
    }

    @Override
    public void attach(SecondaryLevelSink sink) {
        this.sink = sink;
        server.execute(this::sendWorldState);
    }

    @Override
    public void updateFocus(ChunkPos center, int radius) {
        server.execute(() -> stream(center, radius));
    }

    @Override
    public void clientTick() {
        if (++ticks % 20 == 0) {
            server.execute(this::sendWorldState);
        }
    }

    @Override
    public void detach() {
        sink = null;
        server.execute(sent::clear);
    }

    /** Server thread. Sends chunks nearest first and unloads the ones that fell out of range. */
    private void stream(ChunkPos center, int radius) {
        SecondaryLevelSink target = sink;
        ServerLevel level = server.getLevel(dimension);
        if (target == null || level == null) {
            return;
        }
        LongIterator iterator = sent.iterator();
        while (iterator.hasNext()) {
            long key = iterator.nextLong();
            int x = ChunkPos.getX(key);
            int z = ChunkPos.getZ(key);
            if (Math.max(Math.abs(x - center.x), Math.abs(z - center.z)) > radius) {
                target.unloadChunk(x, z);
                iterator.remove();
            }
        }
        for (int ring = 0; ring <= radius; ring++) {
            for (int dx = -ring; dx <= ring; dx++) {
                for (int dz = -ring; dz <= ring; dz++) {
                    if (Math.max(Math.abs(dx), Math.abs(dz)) != ring) {
                        continue;
                    }
                    int x = center.x + dx;
                    int z = center.z + dz;
                    if (sent.add(ChunkPos.asLong(x, z))) {
                        LevelChunk chunk = level.getChunk(x, z);   // loads or generates; debug only
                        ClientboundLevelChunkWithLightPacket packet =
                                new ClientboundLevelChunkWithLightPacket(chunk, level.getLightEngine(), null, null);
                        target.acceptChunk(x, z, packet.getChunkData(), packet.getLightData());
                    }
                }
            }
        }
    }

    /** Server thread. */
    private void sendWorldState() {
        SecondaryLevelSink target = sink;
        ServerLevel level = server.getLevel(dimension);
        if (target != null && level != null) {
            long dayTime = new ClientboundSetTimePacket(level.getGameTime(), level.getDayTime(),
                    level.getGameRules().getBoolean(GameRules.RULE_DAYLIGHT)).getDayTime();
            target.updateWorldState(new WorldState(level.getGameTime(), dayTime,
                    level.getRainLevel(1.0F), level.getThunderLevel(1.0F)));
        }
    }
}
