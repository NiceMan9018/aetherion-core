package com.NiceMan9018.AetherionCore.aetherion_core.nativepack;

import com.NiceMan9018.AetherionCore.aetherion_core.api.viewport.PortalShape;
import com.NiceMan9018.AetherionCore.aetherion_core.api.viewport.PortalTransform;
import com.NiceMan9018.AetherionCore.aetherion_core.portal.PortalOpening;
import com.NiceMan9018.AetherionCore.aetherion_core.world.RenderWorldContext;
import com.NiceMan9018.AetherionCore.aetherion_core.world.WorldContextManager;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;

/**
 * Where a world and another one meet, and what a pack needs to know there about the light of both: they give each other
 * of it. Portals out of sight count too, as their light does not go out when the player turns away.
 *
 * @param center   relative to the camera
 * @param right    unit vector along its width
 * @param strength 0 to 1
 * @param glow     the colour it shines in, 0xRRGGBB, 0 for none
 * @param edge     where the edge of the part that shows the other world is: {@link PortalOpening#edge}
 * @param here     the world the opening is looked at in
 * @param there    the one beyond
 */
record Opening(Vec3 center, Vec3 right, Vec3 up, double width, double height, float strength, int glow, float edge, Side here, Side there) {
    /** Farther from the camera than this its light is not worth asking for at every pixel. */
    private static final double FAR = 48.0;

    /**
     * One world at its end of the opening.
     *
     * @param sun       height of the sun, -1 to 1
     * @param moon      1 at full moon
     * @param fog       the biome's, in sRGB
     * @param dimension as {@code frame.dimension}
     * @param block     light from blocks, 0 to 1
     * @param sky       light from the sky, 0 to 1
     */
    record Side(float sun, float moon, float rain, boolean hasSky, int fog, int dimension, float block, float sky) {
        static Side of(ClientLevel level, Vec3 at, float sunTilt, float partialTick) {
            BlockPos pos = BlockPos.containing(at);
            int light = level.isLoaded(pos) ? LevelRenderer.getLightColor(level, pos) : 0;
            return new Side(FrameBlock.sunDirection(level.getTimeOfDay(partialTick), sunTilt).y, Math.abs(level.getMoonPhase() - 4) / 4.0F,
                    level.getRainLevel(partialTick), level.dimensionType().hasSkyLight(), level.getBiome(pos).value().getFogColor(),
                    level.dimension() == Level.OVERWORLD ? 0 : level.dimension() == Level.NETHER ? 1 : level.dimension() == Level.END ? 2 : 3,
                    (light & 0xFFFF) / 240.0F, (light >>> 16) / 240.0F);
        }
    }

    /** All in the player's world. */
    static List<Opening> around(ClientLevel level, Vec3 camera, float sunTilt, float partialTick) {
        List<Opening> openings = new ArrayList<>();
        for (RenderWorldContext context : WorldContextManager.get().secondaries()) {
            PortalShape.Rect rect = context.opening();
            if (rect == null || context.exchange() <= 0.0F && context.glow() == 0 || rect.center().distanceToSqr(camera) > FAR * FAR || openings.size() == WorldView.MAX_PORTALS) {
                continue;
            }
            openings.add(new Opening(rect.center().subtract(camera), rect.right(), rect.up(), rect.width(), rect.height(), context.exchange(),
                    context.glow(), PortalOpening.edge(context.reveal()), Side.of(level, rect.center(), sunTilt, partialTick),
                    Side.of(context.level(), context.steeringDescriptor().transform().applyToPosition(rect.center()), sunTilt, partialTick)));
        }
        return openings;
    }

    /** The far end of the one that this world is seen through. */
    static List<Opening> into(ClientLevel level, Vec3 camera, ClientLevel home, float sunTilt, float partialTick) {
        for (RenderWorldContext context : WorldContextManager.get().secondaries()) {
            PortalShape.Rect rect = context.level() == level ? context.opening() : null;
            if (rect != null && context.exchange() > 0.0F) {
                PortalTransform transform = context.steeringDescriptor().transform();
                Vec3 center = transform.applyToPosition(rect.center());
                return List.of(new Opening(center.subtract(camera), transform.applyToDirection(rect.right()), transform.applyToDirection(rect.up()),
                        rect.width(), rect.height(), context.exchange(), context.glow(), PortalOpening.edge(context.reveal()), Side.of(level, center, sunTilt, partialTick),
                        Side.of(home, rect.center(), sunTilt, partialTick)));
            }
        }
        return List.of();
    }
}
