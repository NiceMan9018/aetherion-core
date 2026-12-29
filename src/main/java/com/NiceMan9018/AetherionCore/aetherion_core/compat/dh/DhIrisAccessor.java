package com.NiceMan9018.AetherionCore.aetherion_core.compat.dh;

import com.NiceMan9018.AetherionCore.aetherion_core.compat.iris.IrisApiBridge;
import com.seibel.distanthorizons.core.wrapperInterfaces.modAccessor.IIrisAccessor;

/**
 * Tells DH about Aetherion's shader packs where it would ask Iris. DH binds its own accessor only when
 * a mod called {@code iris} is loaded; without one it ignores packs (reversed depth, another vertex
 * layout, its own fade and anti-aliasing). The constants are what DH answers for Iris itself.
 */
final class DhIrisAccessor implements IIrisAccessor {
    @Override
    public String getModName() {
        return "iris";
    }

    @Override
    public boolean isShaderPackInUse() {
        return IrisApiBridge.INSTANCE.isShaderPackInUse();
    }

    @Override
    public boolean isRenderingShadowPass() {
        return IrisApiBridge.INSTANCE.isRenderingShadowPass();
    }

    @Override
    public boolean isReverseZDuringShaders() {
        return false;
    }

    /** False keeps DH on its OpenGL renderer. */
    @Override
    public boolean supportsMultiBackend() {
        return false;
    }

    @Override
    public int getFramebufferDepthTextureId(Object framebuffer) {
        return -1;
    }
}
