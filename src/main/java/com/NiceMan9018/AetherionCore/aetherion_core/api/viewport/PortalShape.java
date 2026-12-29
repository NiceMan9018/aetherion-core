package com.NiceMan9018.AetherionCore.aetherion_core.api.viewport;

import java.util.Objects;
import net.minecraft.world.phys.Vec3;

/** The portal surface, in the viewer's (A) world space. */
public sealed interface PortalShape {

    /** Centre of the surface. */
    Vec3 center();

    /** Unit normal, pointing out of the portal towards the viewer. */
    Vec3 normal();

    /**
     * A rectangle.
     *
     * @param up     unit vector along the rectangle's height, perpendicular to {@code normal}
     * @param width  extent along {@code normal × up}
     * @param height extent along {@code up}
     */
    record Rect(Vec3 center, Vec3 normal, Vec3 up, double width, double height) implements PortalShape {
        public Rect {
            Objects.requireNonNull(center, "center");
            normal = normal.normalize();
            up = up.normalize();
            if (Math.abs(normal.dot(up)) > 1.0E-4) {
                throw new IllegalArgumentException("up must be perpendicular to normal");
            }
            if (!(width > 0) || !(height > 0)) {
                throw new IllegalArgumentException("width and height must be positive");
            }
        }

        public Vec3 right() {
            return normal.cross(up);
        }
    }

    /**
     * Everything but an opening: the camera itself is through the portal, as a third-person one can be while the player is
     * not. The far world is all around it, and the player's own only shows back through the opening, without what stands
     * there between the camera and the opening. One viewport at a time can have this shape.
     *
     * @param opening the portal's surface, its normal towards the camera
     */
    record Around(Rect opening) implements PortalShape {
        public Around {
            Objects.requireNonNull(opening, "opening");
        }

        @Override
        public Vec3 center() {
            return opening.center();
        }

        @Override
        public Vec3 normal() {
            return opening.normal();
        }
    }

    /** The surface, whichever side of it the world behind is drawn on. */
    default Rect surface() {
        return switch (this) {
            case Rect rect -> rect;
            case Around around -> around.opening;
        };
    }
}
