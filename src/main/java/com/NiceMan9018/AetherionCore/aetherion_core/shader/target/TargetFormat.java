package com.NiceMan9018.AetherionCore.aetherion_core.shader.target;

import java.util.HashMap;
import java.util.Map;
import javax.annotation.Nullable;
import org.lwjgl.opengl.GL11C;
import org.lwjgl.opengl.GL12C;
import org.lwjgl.opengl.GL30C;
import org.lwjgl.opengl.GL31C;
import org.lwjgl.opengl.GL33C;

/**
 * A colour-target format a pack can name ({@code const int colortex0Format = RGBA16F;}), with the GL
 * internal format and a matching upload format/type for {@code glTexImage2D(..., null)}.
 *
 * @param integer true for the I/UI formats, which need integer samplers and NEAREST filtering
 */
public record TargetFormat(String name, int internalFormat, int format, int type, boolean integer) {
    private static final Map<String, TargetFormat> BY_NAME = new HashMap<>();

    public static final TargetFormat RGBA8 = add("RGBA8", GL11C.GL_RGBA8, GL11C.GL_RGBA, GL11C.GL_UNSIGNED_BYTE);

    static {
        int ub = GL11C.GL_UNSIGNED_BYTE;
        int b = GL11C.GL_BYTE;
        int us = GL11C.GL_UNSIGNED_SHORT;
        int s = GL11C.GL_SHORT;
        int f = GL11C.GL_FLOAT;
        int ui = GL11C.GL_UNSIGNED_INT;
        int i = GL11C.GL_INT;
        add("R8", GL30C.GL_R8, GL30C.GL_RED, ub);
        add("RG8", GL30C.GL_RG8, GL30C.GL_RG, ub);
        add("RGB8", GL11C.GL_RGB8, GL11C.GL_RGB, ub);
        add("R8_SNORM", GL31C.GL_R8_SNORM, GL30C.GL_RED, b);
        add("RG8_SNORM", GL31C.GL_RG8_SNORM, GL30C.GL_RG, b);
        add("RGB8_SNORM", GL31C.GL_RGB8_SNORM, GL11C.GL_RGB, b);
        add("RGBA8_SNORM", GL31C.GL_RGBA8_SNORM, GL11C.GL_RGBA, b);
        add("R16", GL30C.GL_R16, GL30C.GL_RED, us);
        add("RG16", GL30C.GL_RG16, GL30C.GL_RG, us);
        add("RGB16", GL11C.GL_RGB16, GL11C.GL_RGB, us);
        add("RGBA16", GL11C.GL_RGBA16, GL11C.GL_RGBA, us);
        add("R16_SNORM", GL31C.GL_R16_SNORM, GL30C.GL_RED, s);
        add("RG16_SNORM", GL31C.GL_RG16_SNORM, GL30C.GL_RG, s);
        add("RGB16_SNORM", GL31C.GL_RGB16_SNORM, GL11C.GL_RGB, s);
        add("RGBA16_SNORM", GL31C.GL_RGBA16_SNORM, GL11C.GL_RGBA, s);
        add("R16F", GL30C.GL_R16F, GL30C.GL_RED, f);
        add("RG16F", GL30C.GL_RG16F, GL30C.GL_RG, f);
        add("RGB16F", GL30C.GL_RGB16F, GL11C.GL_RGB, f);
        add("RGBA16F", GL30C.GL_RGBA16F, GL11C.GL_RGBA, f);
        add("R32F", GL30C.GL_R32F, GL30C.GL_RED, f);
        add("RG32F", GL30C.GL_RG32F, GL30C.GL_RG, f);
        add("RGB32F", GL30C.GL_RGB32F, GL11C.GL_RGB, f);
        add("RGBA32F", GL30C.GL_RGBA32F, GL11C.GL_RGBA, f);
        addInt("R8I", GL30C.GL_R8I, GL30C.GL_RED_INTEGER, b);
        addInt("RG8I", GL30C.GL_RG8I, GL30C.GL_RG_INTEGER, b);
        addInt("RGB8I", GL30C.GL_RGB8I, GL30C.GL_RGB_INTEGER, b);
        addInt("RGBA8I", GL30C.GL_RGBA8I, GL30C.GL_RGBA_INTEGER, b);
        addInt("R8UI", GL30C.GL_R8UI, GL30C.GL_RED_INTEGER, ub);
        addInt("RG8UI", GL30C.GL_RG8UI, GL30C.GL_RG_INTEGER, ub);
        addInt("RGB8UI", GL30C.GL_RGB8UI, GL30C.GL_RGB_INTEGER, ub);
        addInt("RGBA8UI", GL30C.GL_RGBA8UI, GL30C.GL_RGBA_INTEGER, ub);
        addInt("R16I", GL30C.GL_R16I, GL30C.GL_RED_INTEGER, s);
        addInt("RG16I", GL30C.GL_RG16I, GL30C.GL_RG_INTEGER, s);
        addInt("RGB16I", GL30C.GL_RGB16I, GL30C.GL_RGB_INTEGER, s);
        addInt("RGBA16I", GL30C.GL_RGBA16I, GL30C.GL_RGBA_INTEGER, s);
        addInt("R16UI", GL30C.GL_R16UI, GL30C.GL_RED_INTEGER, us);
        addInt("RG16UI", GL30C.GL_RG16UI, GL30C.GL_RG_INTEGER, us);
        addInt("RGB16UI", GL30C.GL_RGB16UI, GL30C.GL_RGB_INTEGER, us);
        addInt("RGBA16UI", GL30C.GL_RGBA16UI, GL30C.GL_RGBA_INTEGER, us);
        addInt("R32I", GL30C.GL_R32I, GL30C.GL_RED_INTEGER, i);
        addInt("RG32I", GL30C.GL_RG32I, GL30C.GL_RG_INTEGER, i);
        addInt("RGB32I", GL30C.GL_RGB32I, GL30C.GL_RGB_INTEGER, i);
        addInt("RGBA32I", GL30C.GL_RGBA32I, GL30C.GL_RGBA_INTEGER, i);
        addInt("R32UI", GL30C.GL_R32UI, GL30C.GL_RED_INTEGER, ui);
        addInt("RG32UI", GL30C.GL_RG32UI, GL30C.GL_RG_INTEGER, ui);
        addInt("RGB32UI", GL30C.GL_RGB32UI, GL30C.GL_RGB_INTEGER, ui);
        addInt("RGBA32UI", GL30C.GL_RGBA32UI, GL30C.GL_RGBA_INTEGER, ui);
        add("R3_G3_B2", GL11C.GL_R3_G3_B2, GL11C.GL_RGB, GL12C.GL_UNSIGNED_BYTE_3_3_2);
        add("RGB5_A1", GL11C.GL_RGB5_A1, GL11C.GL_RGBA, GL12C.GL_UNSIGNED_SHORT_5_5_5_1);
        add("RGB10_A2", GL11C.GL_RGB10_A2, GL11C.GL_RGBA, GL12C.GL_UNSIGNED_INT_10_10_10_2);
        addInt("RGB10_A2UI", GL33C.GL_RGB10_A2UI, GL30C.GL_RGBA_INTEGER, GL12C.GL_UNSIGNED_INT_10_10_10_2);
        add("R11F_G11F_B10F", GL30C.GL_R11F_G11F_B10F, GL11C.GL_RGB, f);
        add("RGB9_E5", GL30C.GL_RGB9_E5, GL11C.GL_RGB, f);
        // Unsized names some packs use.
        BY_NAME.put("RGBA", RGBA8);
        BY_NAME.put("RGB", BY_NAME.get("RGB8"));
        BY_NAME.put("RG", BY_NAME.get("RG8"));
        BY_NAME.put("R", BY_NAME.get("R8"));
    }

    private static TargetFormat add(String name, int internal, int format, int type) {
        TargetFormat value = new TargetFormat(name, internal, format, type, false);
        BY_NAME.put(name, value);
        return value;
    }

    private static void addInt(String name, int internal, int format, int type) {
        BY_NAME.put(name, new TargetFormat(name, internal, format, type, true));
    }

    @Nullable
    public static TargetFormat byName(String name) {
        return BY_NAME.get(name);
    }
}
