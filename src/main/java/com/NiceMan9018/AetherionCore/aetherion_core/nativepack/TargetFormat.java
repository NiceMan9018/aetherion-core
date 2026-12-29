package com.NiceMan9018.AetherionCore.aetherion_core.nativepack;

import org.lwjgl.opengl.GL11C;
import org.lwjgl.opengl.GL30C;

/** The formats a pack may give its targets, by OpenGL's names without the prefix. */
enum TargetFormat {
    RGBA8(GL11C.GL_RGBA8, false, 4),
    RGB10_A2(GL11C.GL_RGB10_A2, false, 4),
    R8(GL30C.GL_R8, false, 1),
    RG8(GL30C.GL_RG8, false, 2),
    R16(GL30C.GL_R16, false, 2),
    RG16(GL30C.GL_RG16, false, 4),
    R16F(GL30C.GL_R16F, false, 2),
    RG16F(GL30C.GL_RG16F, false, 4),
    RGBA16F(GL30C.GL_RGBA16F, false, 8),
    R11F_G11F_B10F(GL30C.GL_R11F_G11F_B10F, false, 4),
    R32F(GL30C.GL_R32F, false, 4),
    R8UI(GL30C.GL_R8UI, true, 1),
    /** Two whole numbers from 0 to 255. */
    RG8UI(GL30C.GL_RG8UI, true, 2),
    R16UI(GL30C.GL_R16UI, true, 2);

    final int gl;
    final boolean integer;
    final int bytes;

    TargetFormat(int gl, boolean integer, int bytes) {
        this.gl = gl;
        this.integer = integer;
        this.bytes = bytes;
    }

    /** The GLSL type of a fragment shader's output. */
    String outputType() {
        return !integer ? "vec4" : this == RG8UI ? "uvec2" : "uint";
    }

    static TargetFormat of(PackManifest.Target target) {
        try {
            return valueOf(target.format());
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("target " + target.name() + ": format " + target.format() + " is not one of "
                    + java.util.Arrays.toString(values()));
        }
    }
}
