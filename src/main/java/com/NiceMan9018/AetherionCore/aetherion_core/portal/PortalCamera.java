package com.NiceMan9018.AetherionCore.aetherion_core.portal;

import net.minecraft.client.Camera;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;

/**
 * A vanilla {@link Camera} placed at the virtual camera in a secondary world. Block entity renderers
 * read the dispatcher's camera (distance checks, sign text, beacon beams), so while B's block
 * entities are drawn the dispatcher is given this one. Roll is not carried over.
 */
final class PortalCamera extends Camera {
    void place(Vec3 position, Vec3 look) {
        double horizontal = Math.sqrt(look.x * look.x + look.z * look.z);
        float yaw = (float) (Mth.atan2(-look.x, look.z) * Mth.RAD_TO_DEG);
        float pitch = (float) (Mth.atan2(-look.y, horizontal) * Mth.RAD_TO_DEG);
        setRotation(yaw, pitch, 0.0F);
        setPosition(position);
    }
}
