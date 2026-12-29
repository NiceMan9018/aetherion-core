package net.irisshaders.iris.api.v0;

import java.nio.ByteBuffer;
import java.util.function.IntFunction;

/**
 * Aetherion Core's implementation of the public Iris API (v0), written for compatibility: mods that
 * ask Iris whether a shader pack is in use, or whether the shadow pass is drawing, get Aetherion's
 * answers. This is not Iris and contains no Iris code. Aetherion does not claim the {@code iris} mod
 * id, so mods that reach into Iris's internals still see Iris as absent.
 */
public interface IrisApi {
    static IrisApi getInstance() {
        return com.NiceMan9018.AetherionCore.aetherion_core.compat.iris.IrisApiBridge.INSTANCE;
    }

    /** The API revision this implementation matches. */
    int getMinorApiRevision();

    /** Whether a shader pack is loaded and drawing the world. */
    boolean isShaderPackInUse();

    /** Whether the shader pack's shadow pass is drawing right now (render thread). */
    boolean isRenderingShadowPass();

    /** A screen to pick shader packs: an {@code net.minecraft.client.gui.screens.Screen}. */
    Object openMainIrisScreenObj(Object parent);

    /** The translation key of the shader pack screen's title. */
    String getMainScreenLanguageKey();

    IrisApiConfig getConfig();

    /** A sink for text quads in the vertex format text should be written in. */
    IrisTextVertexSink createTextVertexSink(int maxQuadCount, IntFunction<ByteBuffer> bufferProvider);

    /** The running pack's sun path rotation in degrees, 0 without a pack. */
    float getSunPathRotation();
}
