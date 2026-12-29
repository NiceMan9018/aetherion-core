package com.NiceMan9018.AetherionCore.aetherion_core.world.secondary;

import com.NiceMan9018.AetherionCore.aetherion_core.world.SectionDirtyTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.world.item.JukeboxSong;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.state.BlockState;
import com.NiceMan9018.AetherionCore.aetherion_core.mixin.accessor.LevelRendererAccessor;
import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import java.util.SortedSet;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.server.level.BlockDestructionProgress;
import net.minecraft.world.level.block.LevelEvent;

/**
 * The {@link LevelRenderer} a secondary {@code ClientLevel} talks to. {@code ClientLevel} reports
 * block changes, dirty sections, level events and particles to its renderer; with vanilla's global
 * renderer those would mark the <i>player's</i> sections dirty and play sounds in the player's world.
 * Here they only reach the secondary context, particles its {@code WorldParticles}. Nothing here draws: the world's {@code TerrainRenderer} reads the tracker.
 */
public final class DetachedLevelRenderer extends LevelRenderer {
    private final SectionDirtyTracker dirty;
    /** Null until the level exists ({@link #setParticles}). */
    @javax.annotation.Nullable
    private com.NiceMan9018.AetherionCore.aetherion_core.portal.WorldParticles particles;

    public DetachedLevelRenderer(Minecraft minecraft, SectionDirtyTracker dirty) {
        super(minecraft, minecraft.getEntityRenderDispatcher(), minecraft.getBlockEntityRenderDispatcher(), minecraft.renderBuffers());
        this.dirty = dirty;
    }

    @Override
    public void blockChanged(BlockGetter level, BlockPos pos, BlockState oldState, BlockState newState, int flags) {
        dirty.markBlock(pos.getX(), pos.getY(), pos.getZ());
    }

    @Override
    public void setBlockDirty(BlockPos pos, BlockState oldState, BlockState newState) {
        dirty.markBlock(pos.getX(), pos.getY(), pos.getZ());
    }

    @Override
    public void setSectionDirtyWithNeighbors(int sectionX, int sectionY, int sectionZ) {
        dirty.markWithNeighbors(sectionX, sectionY, sectionZ);
    }

    @Override
    public void setSectionDirty(int sectionX, int sectionY, int sectionZ) {
        dirty.mark(sectionX, sectionY, sectionZ);
    }

    @Override
    public void onChunkLoaded(ChunkPos chunkPos) {
        dirty.markChunksChanged();
    }

    /** Global events (wither spawn, end portal opening) play sounds; never for a world you're not in. */
    @Override
    public void globalLevelEvent(int type, BlockPos pos, int data) {
    }

    /** Only the particles: the level silences its own sounds, and these go past it. */
    @Override
    public void levelEvent(int type, BlockPos pos, int data) {
        if (type == LevelEvent.SOUND_PORTAL_TRAVEL || particles == null) {
            return;
        }
        withLevel(() -> super.levelEvent(type, pos, data));
    }

    /** Lets go of cracks nobody works on any more. */
    @Override
    public void tick() {
        if (particles != null) {
            withLevel(super::tick);
        }
    }

    /** Vanilla's own code reads its level; it has none otherwise, as nothing here draws. */
    private void withLevel(Runnable work) {
        access().aetherion$setLevel(particles.level());
        try {
            work.run();
        } finally {
            access().aetherion$setLevel(null);
        }
    }

    private LevelRendererAccessor access() {
        return (LevelRendererAccessor) (LevelRenderer) this;
    }

    @Override
    public void addParticle(ParticleOptions options, boolean force, double x, double y, double z,
                            double xSpeed, double ySpeed, double zSpeed) {
        addParticle(options, force, false, x, y, z, xSpeed, ySpeed, zSpeed);
    }

    @Override
    public void addParticle(ParticleOptions options, boolean force, boolean decreased, double x, double y, double z,
                            double xSpeed, double ySpeed, double zSpeed) {
        if (particles != null) {
            particles.spawn(options, force, decreased, x, y, z, xSpeed, ySpeed, zSpeed);
        }
    }

    @Override
    public void playJukeboxSong(Holder<JukeboxSong> song, BlockPos pos) {
    }

    @Override
    public void stopJukeboxSongAndNotifyNearby(BlockPos pos) {
    }

    public void setParticles(com.NiceMan9018.AetherionCore.aetherion_core.portal.WorldParticles particles) {
        this.particles = particles;
    }

    @javax.annotation.Nullable
    public com.NiceMan9018.AetherionCore.aetherion_core.portal.WorldParticles particles() {
        return particles;
    }

    /** The cracks in blocks someone is breaking. */
    public Long2ObjectMap<SortedSet<BlockDestructionProgress>> cracks() {
        return access().aetherion$getDestructionProgress();
    }
}
