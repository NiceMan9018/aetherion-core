package com.NiceMan9018.AetherionCore.aetherion_core.world;

import com.NiceMan9018.AetherionCore.aetherion_core.core.RenderThread;
import com.NiceMan9018.AetherionCore.aetherion_core.mixin.accessor.EntityRenderDispatcherAccessor;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.level.Level;

/**
 * Temporarily points the few globals that vanilla and mod renderers/tickers read at a secondary
 * world, and restores them on {@link #close()}. Use with try-with-resources, on the render thread,
 * around B's block-entity ticking and (Phase 4) B's entity/block-entity/particle passes only.
 *
 * <p>Swapped: {@code Minecraft.level}, {@code EntityRenderDispatcher.level},
 * {@code BlockEntityRenderDispatcher.level}. Not swapped: player, camera entity, particle engine,
 * sound manager, level renderer, lightmap (each context has its own or they stay primary).
 * Scopes do not nest.
 */
public final class ContextScope implements AutoCloseable {
    private static boolean active;

    private final Minecraft minecraft;
    private final ClientLevel previousLevel;
    private final Level previousEntityLevel;
    private final Level previousBlockEntityLevel;

    private ContextScope(Minecraft minecraft, ClientLevel target) {
        this.minecraft = minecraft;
        this.previousLevel = minecraft.level;
        this.previousEntityLevel = ((EntityRenderDispatcherAccessor) minecraft.getEntityRenderDispatcher()).aetherion$getLevel();
        this.previousBlockEntityLevel = minecraft.getBlockEntityRenderDispatcher().level;

        minecraft.level = target;
        minecraft.getEntityRenderDispatcher().setLevel(target);
        minecraft.getBlockEntityRenderDispatcher().setLevel(target);
    }

    public static ContextScope enter(RenderWorldContext context) {
        return enter(context.level());
    }

    public static ContextScope enter(ClientLevel level) {
        RenderThread.check();
        if (active) {
            throw new IllegalStateException("ContextScope does not nest");
        }
        active = true;
        return new ContextScope(Minecraft.getInstance(), level);
    }

    public static boolean isActive() {
        return active;
    }

    @Override
    public void close() {
        minecraft.level = previousLevel;
        minecraft.getEntityRenderDispatcher().setLevel(previousEntityLevel);
        minecraft.getBlockEntityRenderDispatcher().setLevel(previousBlockEntityLevel);
        active = false;
    }
}
