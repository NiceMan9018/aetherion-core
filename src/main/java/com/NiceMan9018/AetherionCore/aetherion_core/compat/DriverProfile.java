package com.NiceMan9018.AetherionCore.aetherion_core.compat;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.logging.LogUtils;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL11C;
import org.lwjgl.opengl.KHRDebug;
import org.slf4j.Logger;

/**
 * The game's half of {@code early.DriverRecognition}, which let the NVIDIA driver recognise Minecraft while
 * the window was created: puts the process's command line back, and stops the driver's threaded command
 * submission, which comes with being recognised. Sodium turns that off as well, as a cause of crashes, and
 * here it was slower too (1609 against 2153 FPS, 2026-12-24).
 */
public final class DriverProfile {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final String RESTORE_KEY = "aetherion.early.restoreCommandLine";
    private static final String STATUS_KEY = "aetherion.early.driverStatus";

    private DriverProfile() {
    }

    /** "applied", or why not; "early part not installed" when only the inner mod is on the class path. */
    public static String status() {
        return System.getProperty(STATUS_KEY, "early part not installed");
    }

    /** From the mod's constructor: mods are constructed after the window exists, though not on the render thread. */
    public static void init() {
        if (System.getProperties().remove(RESTORE_KEY) instanceof Runnable restore) {
            restore.run();
            if (status().equals("applied")) { // the NVIDIA driver recognised the game
                RenderSystem.recordRenderCall(DriverProfile::stopThreadedSubmission);
            }
        }
    }

    private static void stopThreadedSubmission() {
        if (GL.getCapabilities().GL_KHR_debug || GL.getCapabilities().OpenGL43) {
            GL11C.glEnable(KHRDebug.GL_DEBUG_OUTPUT_SYNCHRONOUS);
        } else {
            LOGGER.warn("The NVIDIA driver's threaded submission stays on: no KHR_debug");
        }
    }
}
