package com.NiceMan9018.AetherionCore.aetherion_core.api.viewport;

import java.util.EnumSet;
import java.util.Objects;
import java.util.Set;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;

/**
 * Describes one portal into another dimension.
 *
 * @param targetDimension the dimension seen through the portal ("B")
 * @param shape           the portal surface in the viewer's dimension ("A")
 * @param transform       maps A-space positions and directions to B-space
 * @param renderDistance  chunk radius loaded and drawn around the virtual camera, 2..32
 * @param resolutionScale fraction of screen resolution used for B's off-screen targets, (0, 1]
 */
public record ViewportDescriptor(
        ResourceKey<Level> targetDimension,
        PortalShape shape,
        PortalTransform transform,
        int renderDistance,
        float resolutionScale,
        Set<Flag> flags) {

    public enum Flag {
        /** Render a shadow pass for B (shader packs only). */
        SHADOWS,
        /** Render B's entities. The feed supplies them: {@link SecondaryLevelSink#acceptEntityPacket}. */
        ENTITIES
    }

    public ViewportDescriptor {
        Objects.requireNonNull(targetDimension, "targetDimension");
        Objects.requireNonNull(shape, "shape");
        Objects.requireNonNull(transform, "transform");
        if (renderDistance < 2 || renderDistance > 32) {
            throw new IllegalArgumentException("renderDistance must be 2..32, was " + renderDistance);
        }
        if (!(resolutionScale > 0.0F && resolutionScale <= 1.0F)) {
            throw new IllegalArgumentException("resolutionScale must be in (0, 1], was " + resolutionScale);
        }
        flags = flags.isEmpty() ? Set.of() : Set.copyOf(EnumSet.copyOf(flags));
    }

    public ViewportDescriptor withPlacement(PortalShape newShape, PortalTransform newTransform) {
        return new ViewportDescriptor(targetDimension, newShape, newTransform, renderDistance, resolutionScale, flags);
    }
}
