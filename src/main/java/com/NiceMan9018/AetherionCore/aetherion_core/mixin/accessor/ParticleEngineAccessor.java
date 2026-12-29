package com.NiceMan9018.AetherionCore.aetherion_core.mixin.accessor;

import it.unimi.dsi.fastutil.objects.Object2IntOpenHashMap;
import java.util.Map;
import java.util.Queue;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.particle.Particle;
import net.minecraft.client.particle.ParticleEngine;
import net.minecraft.client.particle.ParticleRenderType;
import net.minecraft.client.particle.TrackingEmitter;
import net.minecraft.core.particles.ParticleGroup;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.gen.Accessor;

/** The particle engine's particles: for the particle budget (P.5), and to exchange them for those of a world behind a portal. */
@Mixin(ParticleEngine.class)
public interface ParticleEngineAccessor {
    @Accessor("particles")
    Map<ParticleRenderType, Queue<Particle>> aetherion$particles();

    @Mutable
    @Accessor("particles")
    void aetherion$setParticles(Map<ParticleRenderType, Queue<Particle>> value);

    @Accessor("trackingEmitters")
    Queue<TrackingEmitter> aetherion$emitters();

    @Mutable
    @Accessor("trackingEmitters")
    void aetherion$setEmitters(Queue<TrackingEmitter> value);

    @Accessor("particlesToAdd")
    Queue<Particle> aetherion$toAdd();

    @Mutable
    @Accessor("particlesToAdd")
    void aetherion$setToAdd(Queue<Particle> value);

    @Accessor("trackedParticleCounts")
    Object2IntOpenHashMap<ParticleGroup> aetherion$counts();

    @Mutable
    @Accessor("trackedParticleCounts")
    void aetherion$setCounts(Object2IntOpenHashMap<ParticleGroup> value);

    @Accessor("level")
    ClientLevel aetherion$getLevel();

    @Accessor("level")
    void aetherion$setLevel(ClientLevel value);
}
