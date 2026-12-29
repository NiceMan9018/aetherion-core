package com.NiceMan9018.AetherionCore.aetherion_core.mixin.accessor;

import net.minecraft.client.particle.Particle;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** A particle's current and previous-tick position (it is drawn between the two), and its alpha. */
@Mixin(Particle.class)
public interface ParticleAccessor {
    @Accessor("x")
    double aetherion$x();

    @Accessor("y")
    double aetherion$y();

    @Accessor("z")
    double aetherion$z();

    @Accessor("xo")
    double aetherion$xo();

    @Accessor("yo")
    double aetherion$yo();

    @Accessor("zo")
    double aetherion$zo();

    @Accessor("xo")
    void aetherion$setXo(double value);

    @Accessor("yo")
    void aetherion$setYo(double value);

    @Accessor("zo")
    void aetherion$setZo(double value);

    @Accessor("alpha")
    float aetherion$alpha();

    @Accessor("alpha")
    void aetherion$setAlpha(float value);

    @Accessor("hasPhysics")
    boolean aetherion$hasPhysics();

    @Accessor("hasPhysics")
    void aetherion$setHasPhysics(boolean value);
}
