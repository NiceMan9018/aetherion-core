package com.NiceMan9018.AetherionCore.aetherion_core.debug;

import com.NiceMan9018.AetherionCore.aetherion_core.api.AetherionApi;
import com.NiceMan9018.AetherionCore.aetherion_core.api.viewport.PortalShape;
import com.NiceMan9018.AetherionCore.aetherion_core.api.viewport.PortalTransform;
import com.NiceMan9018.AetherionCore.aetherion_core.api.viewport.ViewportDescriptor;
import com.NiceMan9018.AetherionCore.aetherion_core.api.viewport.ViewportHandle;
import com.NiceMan9018.AetherionCore.aetherion_core.chunk.TerrainRenderer;
import com.NiceMan9018.AetherionCore.aetherion_core.world.RenderWorldContext;
import com.NiceMan9018.AetherionCore.aetherion_core.world.WorldContextManager;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import net.minecraft.client.Minecraft;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.dimension.DimensionType;
import net.minecraft.world.phys.Vec3;

/** Opens development viewports in front of the player, mapping coordinates like a Nether portal. */
public final class DebugViewports {
    private static final List<ViewportHandle> handles = new ArrayList<>();

    private DebugViewports() {
    }

    public static ViewportHandle open(ResourceKey<Level> target, int radius) {
        return open(target, radius, false);
    }

    /** @param through as if the camera had gone through the portal, and looked back */
    public static ViewportHandle open(ResourceKey<Level> target, int radius, boolean through) {
        close();
        return add(target, radius, 0.0, 2.0, through);
    }

    /** Two side by side, to different worlds. */
    public static void openTwo(ResourceKey<Level> left, int leftRadius, ResourceKey<Level> right, int rightRadius) {
        close();
        add(left, leftRadius, -0.6, 1.0, false);
        add(right, rightRadius, 0.6, 1.0, false);
    }

    /** @param aside blocks to the right of the middle */
    private static ViewportHandle add(ResourceKey<Level> target, int radius, double aside, double width, boolean through) {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.level == null || minecraft.player == null) {
            throw new IllegalStateException("No world loaded");
        }
        IntegratedServerDebugFeed feed = IntegratedServerDebugFeed.create(minecraft, target);

        DimensionType here = minecraft.level.dimensionType();
        DimensionType there = minecraft.level.registryAccess().registryOrThrow(Registries.DIMENSION_TYPE)
                .getOrThrow(feed.spec().dimensionType());
        double scale = here.coordinateScale() / there.coordinateScale();

        Vec3 eye = minecraft.player.getEyePosition();
        Vec3 look = minecraft.player.getLookAngle();
        Vec3 flat = new Vec3(look.x, 0.0, look.z);
        Vec3 facing = flat.lengthSqr() < 1.0E-6 ? new Vec3(0.0, 0.0, 1.0) : flat.normalize();
        Vec3 up = new Vec3(0.0, 1.0, 0.0);
        PortalShape.Rect opening = new PortalShape.Rect(eye.add(facing.scale(2.0)).add(facing.cross(up).scale(aside)), facing.scale(-1.0), up, width, 3.0);
        PortalShape shape = through ? new PortalShape.Around(opening) : opening;

        Vec3 mapped = new Vec3(eye.x * scale, eye.y, eye.z * scale);
        PortalTransform transform = PortalTransform.translation(eye, mapped);

        ViewportHandle handle = AetherionApi.viewports().register(
                new ViewportDescriptor(target, shape, transform, radius, 1.0F, Set.of()), feed);
        handles.add(handle);
        return handle;
    }

    public static boolean close() {
        boolean any = handles.stream().anyMatch(ViewportHandle::isOpen);
        handles.forEach(ViewportHandle::close);
        handles.clear();
        return any;
    }

    /** All worlds behind portals have all their chunks, those in sight built. */
    static boolean ready() {
        boolean all = !WorldContextManager.get().secondaries().isEmpty();
        for (RenderWorldContext context : WorldContextManager.get().secondaries()) {
            TerrainRenderer terrain = context.portalRenderer() == null ? null : context.portalRenderer().terrain();
            int across = 2 * context.steeringDescriptor().renderDistance() + 1;
            all &= terrain != null && terrain.stats.visible > 0 && terrain.unbuiltVisible() == 0
                    && context.level().getChunkSource().getLoadedChunksCount() >= across * across;
        }
        return all;
    }
}
