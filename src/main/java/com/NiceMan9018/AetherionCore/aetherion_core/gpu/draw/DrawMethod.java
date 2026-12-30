package com.NiceMan9018.AetherionCore.aetherion_core.gpu.draw;

import com.mojang.logging.LogUtils;
import java.util.Locale;
import org.lwjgl.opengl.GL11C;
import org.slf4j.Logger;

/**
 * Tier A: whether terrain is drawn with {@code glMultiDrawElementsIndirect} or, like tier B, with
 * {@code glMultiDrawElementsBaseVertex}. Intel's Windows driver (UHD Graphics 620, 31.0.101.2127) drew the first one
 * correctly but reported GL_INVALID_OPERATION for each call, up to 7000 a second, and Minecraft writes every one
 * to its log. So Intel starts with the second, and the first draws on any card are checked for errors.
 * Render thread only.
 */
public final class DrawMethod {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final int CHECKED_DRAWS = 16;
    /** Tests: {@code direct} as on Intel, {@code fail} as if the driver refused the first indirect draw. */
    private static final String TEST = System.getProperty("aetherion.drawMethod", "");

    private static Boolean direct;
    private static int checksLeft = CHECKED_DRAWS;
    /** Terrain draw calls of each kind, for the tests. */
    public static long indirectDraws;
    public static long directDraws;

    private DrawMethod() {
    }

    /** Whether tier A draws without the indirect buffer. */
    public static boolean direct() {
        if (direct == null) {
            String vendor = GL11C.glGetString(GL11C.GL_VENDOR);
            boolean intel = vendor != null && vendor.toLowerCase(Locale.ROOT).contains("intel");
            direct = intel || TEST.equals("direct");
            if (direct) {
                LOGGER.info("Terrain is drawn without indirect draws ({})", vendor);
            }
        }
        return direct;
    }

    /** Before a draw: leaves no older error behind that {@link #check} would blame on it. */
    static void prepare() {
        for (int i = 0; checksLeft > 0 && i < 64 && GL11C.glGetError() != GL11C.GL_NO_ERROR; i++) {
            // somebody else's
        }
    }

    /** After a draw: the first ones are asked for errors, which is too slow to go on with. */
    static void check(boolean indirect) {
        if (checksLeft <= 0) {
            return;
        }
        checksLeft--;
        int error = GL11C.glGetError();
        if (indirect && TEST.equals("fail")) {
            error = GL11C.GL_INVALID_OPERATION;
        }
        if (error == GL11C.GL_NO_ERROR) {
            return;
        }
        if (indirect) {
            direct = true;
            checksLeft = CHECKED_DRAWS;
            LOGGER.warn("The graphics driver reports error 0x{} for indirect draws; terrain is drawn without them from now on",
                    Integer.toHexString(error));
        } else {
            checksLeft = 0;
            LOGGER.warn("The graphics driver reports error 0x{} for terrain draws", Integer.toHexString(error));
        }
    }
}
