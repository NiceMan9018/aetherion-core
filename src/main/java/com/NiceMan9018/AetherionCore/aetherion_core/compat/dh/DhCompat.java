package com.NiceMan9018.AetherionCore.aetherion_core.compat.dh;

import com.mojang.logging.LogUtils;
import com.NiceMan9018.AetherionCore.aetherion_core.shader.ShaderPackManager;
import com.NiceMan9018.AetherionCore.aetherion_core.shader.pack.ShaderPack;
import com.NiceMan9018.AetherionCore.aetherion_core.shader.uniform.UniformValues;
import javax.annotation.Nullable;
import net.neoforged.fml.ModList;
import org.joml.Matrix4f;
import org.slf4j.Logger;

/**
 * Entry point of the Distant Horizons (DH) support. Safe to load without DH: only {@link DhBridge}
 * and {@link DhIrisAccessor} name DH's classes, and they are reached from here once DH is there.
 */
public final class DhCompat {
    public static final String MODID = "distanthorizons";
    private static final Logger LOGGER = LogUtils.getLogger();

    private static boolean connected;
    /** The pack last loaded again because DH was switched on or off; once each, so a failing load does not repeat. */
    @Nullable
    private static ShaderPack reloaded;

    private DhCompat() {
    }

    /**
     * Called from the mod constructor: DH reads its mod accessors into static fields from its client
     * setup on, so Aetherion's has to be bound before that.
     */
    public static void init() {
        if (!ModList.get().isLoaded(MODID)) {
            return;
        }
        try {
            DhBridge.connect();
            connected = true;
            LOGGER.info("[Aetherion] Distant Horizons found, connected");
        } catch (LinkageError | RuntimeException e) {
            // The accessor is an internal class of DH, not its API: an update may change it.
            LOGGER.error("[Aetherion] This version of Distant Horizons is not supported; its terrain may be wrong under shader packs", e);
        }
    }

    /** DH is installed and knows about Aetherion's shader packs. */
    public static boolean connected() {
        return connected;
    }

    /** DH is there, ready and switched on: packs see {@code DISTANT_HORIZONS}. */
    public static boolean rendering() {
        return connected && DhBridge.rendering();
    }

    /** Loads the pack again when DH was switched on or off since: its macros and programs change. */
    public static void syncPack(@Nullable ShaderPack pack) {
        if (connected && pack != null && pack != reloaded && pack.environment().distantHorizons() != DhBridge.rendering()) {
            reloaded = pack;
            LOGGER.info("[Aetherion] Distant Horizons switched {}: loading {} again", DhBridge.rendering() ? "on" : "off", pack.name());
            ShaderPackManager.reloadForMacros();
        }
    }

    /** This frame's DH clip planes and projection. */
    public static void planes(float partialTick, UniformValues values) {
        if (rendering()) {
            float[] planes = DhBridge.planes(partialTick);
            values.distantHorizons(planes[0], planes[1], (int) planes[2]);
        }
    }

    /** DH's solid or translucent terrain with these matrices, into the shadow maps; false when it could not draw. */
    public static boolean drawShadow(boolean translucent, Matrix4f modelView, Matrix4f projection, float partialTick) {
        return rendering() && DhBridge.drawShadow(translucent, modelView, projection, partialTick);
    }

    /** @param packDraws the pack draws DH's terrain in this frame */
    public static void prepare(boolean packDraws) {
        if (connected) {
            DhBridge.prepare(packDraws);
        }
    }
}
