package com.NiceMan9018.AetherionCore.aetherion_core.api.event;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.neoforged.bus.api.Event;

/**
 * Lifecycle of secondary levels, posted on {@code NeoForge.EVENT_BUS} on the render thread.
 *
 * <p>Secondary levels deliberately do <b>not</b> fire NeoForge's {@code LevelEvent} or
 * {@code ChunkEvent}, so minimaps and other world-tracking mods don't mistake them for the
 * player's world. Mods that do want them listen here.
 */
public abstract class SecondaryLevelEvent extends Event {
    private final ClientLevel level;

    protected SecondaryLevelEvent(ClientLevel level) {
        this.level = level;
    }

    public ClientLevel getLevel() {
        return level;
    }

    public static final class Load extends SecondaryLevelEvent {
        public Load(ClientLevel level) {
            super(level);
        }
    }

    public static final class Unload extends SecondaryLevelEvent {
        public Unload(ClientLevel level) {
            super(level);
        }
    }

    public static final class ChunkLoad extends SecondaryLevelEvent {
        private final ChunkAccess chunk;

        public ChunkLoad(ClientLevel level, ChunkAccess chunk) {
            super(level);
            this.chunk = chunk;
        }

        public ChunkAccess getChunk() {
            return chunk;
        }
    }

    public static final class ChunkUnload extends SecondaryLevelEvent {
        private final ChunkAccess chunk;

        public ChunkUnload(ClientLevel level, ChunkAccess chunk) {
            super(level);
            this.chunk = chunk;
        }

        public ChunkAccess getChunk() {
            return chunk;
        }
    }
}
