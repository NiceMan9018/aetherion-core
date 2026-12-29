package com.NiceMan9018.AetherionCore.aetherion_core.api;

import com.NiceMan9018.AetherionCore.aetherion_core.api.viewport.ViewportRegistry;
import it.unimi.dsi.fastutil.longs.LongSet;
import java.util.Objects;
import javax.annotation.Nullable;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;

/**
 * Entry point for companion mods. Everything under {@code api} is the stable surface;
 * nothing outside it should be referenced by other mods. Client side only.
 */
public final class AetherionApi {
    /** Goes up when something is added here. */
    public static final int VERSION = 1;

    @Nullable
    private static AetherionEngine engine;

    private AetherionApi() {
    }

    /** Registers and closes viewports into other dimensions. Render thread only. */
    public static ViewportRegistry viewports() {
        return engine().viewports();
    }

    /**
     * Leaves the portal blocks ({@link net.minecraft.world.level.block.Portal}) at these positions out of the terrain of every loaded world of {@code dimension},
     * the player's and those behind viewports; for what a viewport is drawn in place of. They stay in the
     * world otherwise. Replaces the positions given before; an empty set shows them again. Render thread only.
     */
    public static void hideBlocks(ResourceKey<Level> dimension, LongSet positions) {
        engine().hideBlocks(dimension, positions);
    }

    /**
     * Whether this box of the player's world is left out of the picture right now, because the camera is through a portal
     * and the box stands between it and the opening ({@link com.NiceMan9018.AetherionCore.aetherion_core.api.viewport.PortalShape.Around}).
     * For what a mod draws in the world itself, such as outlines. Render thread only.
     */
    public static boolean isLeftOut(AABB box) {
        return engine().isLeftOut(box);
    }

    /** Aetherion Core calls this once as the game starts. Not for other mods. */
    public static void connect(AetherionEngine implementation) {
        if (engine != null) {
            throw new IllegalStateException("Aetherion Core is connected already");
        }
        engine = Objects.requireNonNull(implementation, "implementation");
    }

    static AetherionEngine engine() {
        if (engine == null) {
            throw new IllegalStateException("Aetherion Core is not running: it is missing, has not started yet, or this is a server");
        }
        return engine;
    }

    /** The seed of the player's world for {@link com.NiceMan9018.AetherionCore.aetherion_core.api.viewport.SecondaryLevelSpec}. */
    public static long biomeZoomSeed() {
        return engine().biomeZoomSeed();
    }
}
