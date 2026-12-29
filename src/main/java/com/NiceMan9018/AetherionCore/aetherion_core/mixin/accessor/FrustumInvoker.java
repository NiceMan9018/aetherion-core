package com.NiceMan9018.AetherionCore.aetherion_core.mixin.accessor;

import net.minecraft.client.renderer.culling.Frustum;
import org.joml.FrustumIntersection;
import org.joml.Matrix4f;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;
import org.spongepowered.asm.mixin.gen.Invoker;

/** Direct access to vanilla's frustum, so boxes are tested without allocating an AABB each. */
@Mixin(Frustum.class)
public interface FrustumInvoker {
    @Invoker("cubeInFrustum")
    boolean aetherion$cubeInFrustum(double minX, double minY, double minZ, double maxX, double maxY, double maxZ);

    @Accessor("intersection")
    FrustumIntersection aetherion$intersection();

    @Accessor("matrix")
    Matrix4f aetherion$matrix();

    @Accessor("camX")
    double aetherion$camX();

    @Accessor("camY")
    double aetherion$camY();

    @Accessor("camZ")
    double aetherion$camZ();
}
