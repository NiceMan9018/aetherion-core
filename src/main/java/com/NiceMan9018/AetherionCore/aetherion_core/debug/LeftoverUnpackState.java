package com.NiceMan9018.AetherionCore.aetherion_core.debug;

import com.NiceMan9018.AetherionCore.aetherion_core.Aetherion_core;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ViewportEvent;
import org.lwjgl.opengl.GL11C;

/**
 * Self-test: while armed, every frame leaves pixel-unpack state the way vanilla's texture uploads can
 * (row length and skips of another image), after the lightmap upload and before the level renders,
 * where a shader pack's pipeline is created. Reproduces the user's driver crash on joining a world
 * with a pack selected (2026-12-17); see {@code shader/target/PixelUnpack}.
 */
@EventBusSubscriber(modid = Aetherion_core.MODID, value = Dist.CLIENT)
final class LeftoverUnpackState {
    static volatile boolean armed;
    static final int VALUE = 4096;

    private LeftoverUnpackState() {
    }

    @SubscribeEvent
    static void onCameraAngles(ViewportEvent.ComputeCameraAngles event) {
        if (armed) {
            GL11C.glPixelStorei(GL11C.GL_UNPACK_ROW_LENGTH, VALUE);
            GL11C.glPixelStorei(GL11C.GL_UNPACK_SKIP_ROWS, VALUE);
            GL11C.glPixelStorei(GL11C.GL_UNPACK_SKIP_PIXELS, VALUE);
        }
    }

    /**
     * Disarms, then checks {@code PixelUnpack} on its own: with leftover values set, uploads inside it see
     * tight defaults, and the leftover values are back after it. Puts the defaults back at the end.
     */
    static boolean disarmAndCheckRestore() {
        armed = false;
        GL11C.glPixelStorei(GL11C.GL_UNPACK_ROW_LENGTH, VALUE);
        GL11C.glPixelStorei(GL11C.GL_UNPACK_SKIP_ROWS, VALUE);
        GL11C.glPixelStorei(GL11C.GL_UNPACK_SKIP_PIXELS, VALUE);
        boolean tightInside;
        try (com.NiceMan9018.AetherionCore.aetherion_core.shader.target.PixelUnpack ignored =
                     com.NiceMan9018.AetherionCore.aetherion_core.shader.target.PixelUnpack.tight()) {
            tightInside = GL11C.glGetInteger(GL11C.GL_UNPACK_ROW_LENGTH) == 0 && GL11C.glGetInteger(GL11C.GL_UNPACK_SKIP_ROWS) == 0
                    && GL11C.glGetInteger(GL11C.GL_UNPACK_SKIP_PIXELS) == 0 && GL11C.glGetInteger(GL11C.GL_UNPACK_ALIGNMENT) == 1;
        }
        boolean restored = GL11C.glGetInteger(GL11C.GL_UNPACK_ROW_LENGTH) == VALUE
                && GL11C.glGetInteger(GL11C.GL_UNPACK_SKIP_ROWS) == VALUE && GL11C.glGetInteger(GL11C.GL_UNPACK_SKIP_PIXELS) == VALUE;
        GL11C.glPixelStorei(GL11C.GL_UNPACK_ROW_LENGTH, 0);
        GL11C.glPixelStorei(GL11C.GL_UNPACK_SKIP_ROWS, 0);
        GL11C.glPixelStorei(GL11C.GL_UNPACK_SKIP_PIXELS, 0);
        return tightInside && restored;
    }
}
