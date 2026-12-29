package com.NiceMan9018.AetherionCore.aetherion_core.world.secondary;

import com.NiceMan9018.AetherionCore.aetherion_core.api.viewport.SecondaryLevelSink;
import com.NiceMan9018.AetherionCore.aetherion_core.api.viewport.WorldState;
import com.NiceMan9018.AetherionCore.aetherion_core.core.RenderThread;
import java.util.BitSet;
import java.util.Iterator;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.function.Consumer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.network.protocol.game.ClientboundLevelChunkPacketData;
import net.minecraft.network.protocol.game.ClientboundLightUpdatePacketData;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.DataLayer;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.lighting.LevelLightEngine;

/**
 * The {@link SecondaryLevelSink} handed to feeds. Calls from any thread are queued (MPSC) and
 * applied to the secondary level on the render thread by {@link #drain}, mirroring what
 * {@code ClientPacketListener} does for the player's world — but without going through the
 * packet listener, so mods hooking packet handling never see secondary data. Entity packets are the
 * exception: the listener handles those with its level swapped ({@link SecondaryEntityPackets}).
 */
public final class SecondaryChunkIngest implements SecondaryLevelSink {
    private final ClientLevel level;
    private final Queue<Consumer<ClientLevel>> pending = new ConcurrentLinkedQueue<>();
    private volatile boolean closed;

    // Render-thread state.
    private int focusX;
    private int focusZ;
    private int storageRange;
    private long chunksApplied;
    private long chunksIgnored;
    private long entityPacketsIgnored;

    public SecondaryChunkIngest(ClientLevel level, int chunkRadius) {
        this.level = level;
        this.storageRange = storageRange(chunkRadius);
    }

    /** Same formula as {@code ClientChunkCache.calculateStorageRange}. */
    private static int storageRange(int radius) {
        return Math.max(2, radius) + 3;
    }

    // ---------------------------------------------------------------- sink (any thread)

    @Override
    public void acceptChunk(int chunkX, int chunkZ, ClientboundLevelChunkPacketData chunk, ClientboundLightUpdatePacketData light) {
        enqueue(lvl -> applyChunk(lvl, chunkX, chunkZ, chunk, light));
    }

    @Override
    public void unloadChunk(int chunkX, int chunkZ) {
        enqueue(lvl -> applyUnload(lvl, chunkX, chunkZ));
    }

    @Override
    public void updateLight(int chunkX, int chunkZ, ClientboundLightUpdatePacketData light) {
        enqueue(lvl -> lvl.queueLightUpdate(() -> applyLightData(lvl, chunkX, chunkZ, light)));
    }

    @Override
    public void updateBlock(BlockPos pos, BlockState state) {
        BlockPos immutable = pos.immutable();
        enqueue(lvl -> lvl.setServerVerifiedBlockState(immutable, state, 19));
    }

    @Override
    public void updateBlockEntity(ClientboundBlockEntityDataPacket packet) {
        enqueue(lvl -> lvl.getBlockEntity(packet.getPos(), packet.getType()).ifPresent(blockEntity -> {
            var connection = Minecraft.getInstance().getConnection();
            if (connection != null) {
                blockEntity.onDataPacket(connection.getConnection(), packet, lvl.registryAccess());
            }
        }));
    }

    @Override
    public void updateWorldState(WorldState state) {
        enqueue(lvl -> {
            lvl.setGameTime(state.gameTime());
            lvl.setDayTime(state.dayTime());
            lvl.setRainLevel(state.rainLevel());
            lvl.setThunderLevel(state.thunderLevel());
        });
    }

    @Override
    public void acceptEntityPacket(Packet<? super ClientGamePacketListener> packet) {
        enqueue(lvl -> {
            if (!SecondaryEntityPackets.apply(lvl, packet)) {
                entityPacketsIgnored++;
            }
        });
    }

    private void enqueue(Consumer<ClientLevel> op) {
        if (!closed) {
            pending.add(op);
        }
    }

    // ---------------------------------------------------------------- render thread

    /** Re-centres the chunk storage; chunks outside the new range are dropped on arrival. */
    public void setFocus(ChunkPos center, int chunkRadius) {
        RenderThread.check();
        focusX = center.x;
        focusZ = center.z;
        storageRange = storageRange(chunkRadius);
        level.getChunkSource().updateViewCenter(center.x, center.z);
        level.getChunkSource().updateViewRadius(chunkRadius);
    }

    /** Applies queued operations until the queue is empty or {@code budgetNanos} has been spent. */
    public void drain(long budgetNanos) {
        RenderThread.check();
        long deadline = System.nanoTime() + budgetNanos;
        Consumer<ClientLevel> op;
        while ((op = pending.poll()) != null) {
            op.accept(level);
            if (System.nanoTime() > deadline) {
                break;
            }
        }
    }

    public int pendingCount() {
        return pending.size();
    }

    public long chunksApplied() {
        return chunksApplied;
    }

    public long chunksIgnored() {
        return chunksIgnored;
    }

    public long entityPacketsIgnored() {
        return entityPacketsIgnored;
    }

    public void close() {
        closed = true;
        pending.clear();
    }

    private void applyChunk(ClientLevel lvl, int x, int z, ClientboundLevelChunkPacketData chunk, ClientboundLightUpdatePacketData light) {
        if (Math.abs(x - focusX) > storageRange || Math.abs(z - focusZ) > storageRange) {
            chunksIgnored++;   // arrived after the focus moved on
            return;
        }
        lvl.getChunkSource().replaceWithPacketData(x, z, chunk.getReadBuffer(), chunk.getHeightmaps(), chunk.getBlockEntitiesTagsConsumer(x, z));
        chunksApplied++;
        lvl.queueLightUpdate(() -> {
            applyLightData(lvl, x, z, light);
            LevelChunk loaded = lvl.getChunkSource().getChunk(x, z, false);
            if (loaded != null) {
                enableChunkLight(lvl, loaded, x, z);
            }
        });
    }

    private static void applyUnload(ClientLevel lvl, int x, int z) {
        ChunkPos pos = new ChunkPos(x, z);
        lvl.getChunkSource().drop(pos);
        lvl.queueLightUpdate(() -> {
            LevelLightEngine light = lvl.getLightEngine();
            light.setLightEnabled(pos, false);
            for (int i = light.getMinLightSection(); i < light.getMaxLightSection(); i++) {
                SectionPos section = SectionPos.of(pos, i);
                light.queueSectionData(LightLayer.BLOCK, section, null);
                light.queueSectionData(LightLayer.SKY, section, null);
            }
            for (int y = lvl.getMinSection(); y < lvl.getMaxSection(); y++) {
                light.updateSectionStatus(SectionPos.of(pos, y), true);
            }
        });
    }

    private static void enableChunkLight(ClientLevel lvl, LevelChunk chunk, int x, int z) {
        LevelLightEngine light = lvl.getChunkSource().getLightEngine();
        LevelChunkSection[] sections = chunk.getSections();
        ChunkPos pos = chunk.getPos();
        for (int i = 0; i < sections.length; i++) {
            int sectionY = lvl.getSectionYFromSectionIndex(i);
            light.updateSectionStatus(SectionPos.of(pos, sectionY), sections[i].hasOnlyAir());
            lvl.setSectionDirtyWithNeighbors(x, sectionY, z);
        }
    }

    private static void applyLightData(ClientLevel lvl, int x, int z, ClientboundLightUpdatePacketData data) {
        LevelLightEngine light = lvl.getChunkSource().getLightEngine();
        readSectionList(lvl, x, z, light, LightLayer.SKY, data.getSkyYMask(), data.getEmptySkyYMask(), data.getSkyUpdates().iterator());
        readSectionList(lvl, x, z, light, LightLayer.BLOCK, data.getBlockYMask(), data.getEmptyBlockYMask(), data.getBlockUpdates().iterator());
        light.setLightEnabled(new ChunkPos(x, z), true);
    }

    private static void readSectionList(ClientLevel lvl, int x, int z, LevelLightEngine light, LightLayer layer,
                                        BitSet mask, BitSet emptyMask, Iterator<byte[]> updates) {
        for (int i = 0; i < light.getLightSectionCount(); i++) {
            int sectionY = light.getMinLightSection() + i;
            boolean hasData = mask.get(i);
            boolean empty = emptyMask.get(i);
            if (hasData || empty) {
                light.queueSectionData(layer, SectionPos.of(x, sectionY, z),
                        hasData ? new DataLayer(updates.next().clone()) : new DataLayer());
                lvl.setSectionDirtyWithNeighbors(x, sectionY, z);
            }
        }
    }
}
