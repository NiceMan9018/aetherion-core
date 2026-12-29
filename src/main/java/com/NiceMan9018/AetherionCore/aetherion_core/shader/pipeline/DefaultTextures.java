package com.NiceMan9018.AetherionCore.aetherion_core.shader.pipeline;

import com.NiceMan9018.AetherionCore.aetherion_core.shader.target.PixelUnpack;
import com.NiceMan9018.AetherionCore.aetherion_core.shader.pbr.PbrTextures;
import com.mojang.blaze3d.platform.GlStateManager;
import org.lwjgl.opengl.GL11C;
import org.lwjgl.opengl.GL12C;
import org.lwjgl.opengl.GL14C;
import org.lwjgl.opengl.GL30C;
import org.lwjgl.system.MemoryStack;

/**
 * 1×1 stand-ins for textures a pack samples that Aetherion does not produce yet (Phase 4b.5):
 * shadow maps (depth 1.0 = "nothing casts a shadow", plain and with compare mode for
 * {@code sampler2DShadow}), shadow colour (white), and the resource pack's normal and specular
 * atlases (flat normal, no specular). Render thread only.
 */
final class DefaultTextures implements AutoCloseable {
    private final int white;
    private final int black;
    private final int flatNormal;
    private final int shadowDepth;
    private final int shadowDepthCompare;

    DefaultTextures() {
        white = colour(0xFFFFFFFF);
        black = colour(PbrTextures.DEFAULT_SPECULAR);
        flatNormal = colour(PbrTextures.DEFAULT_NORMAL);
        shadowDepth = depth(false);
        shadowDepthCompare = depth(true);
        GlStateManager._bindTexture(0);
    }

    private static int colour(int abgr) {
        int id = GlStateManager._genTexture();
        GlStateManager._bindTexture(id);
        try (MemoryStack stack = MemoryStack.stackPush()) {
            var pixel = stack.malloc(4);
            pixel.putInt(0, abgr);
            try (PixelUnpack ignored = PixelUnpack.tight()) {
                GL11C.glTexImage2D(GL11C.GL_TEXTURE_2D, 0, GL11C.GL_RGBA8, 1, 1, 0, GL11C.GL_RGBA, GL11C.GL_UNSIGNED_BYTE, pixel);
            }
        }
        parameters();
        return id;
    }

    private static int depth(boolean compare) {
        int id = GlStateManager._genTexture();
        GlStateManager._bindTexture(id);
        try (MemoryStack stack = MemoryStack.stackPush()) {
            var pixel = stack.mallocFloat(1);
            pixel.put(0, 1.0F);
            try (PixelUnpack ignored = PixelUnpack.tight()) {
                GL11C.glTexImage2D(GL11C.GL_TEXTURE_2D, 0, GL30C.GL_DEPTH_COMPONENT32F, 1, 1, 0, GL11C.GL_DEPTH_COMPONENT,
                        GL11C.GL_FLOAT, pixel);
            }
        }
        parameters();
        if (compare) {
            GL11C.glTexParameteri(GL11C.GL_TEXTURE_2D, GL14C.GL_TEXTURE_COMPARE_MODE, GL30C.GL_COMPARE_REF_TO_TEXTURE);
            GL11C.glTexParameteri(GL11C.GL_TEXTURE_2D, GL14C.GL_TEXTURE_COMPARE_FUNC, GL11C.GL_LEQUAL);
        }
        return id;
    }

    private static void parameters() {
        GL11C.glTexParameteri(GL11C.GL_TEXTURE_2D, GL11C.GL_TEXTURE_MIN_FILTER, GL11C.GL_NEAREST);
        GL11C.glTexParameteri(GL11C.GL_TEXTURE_2D, GL11C.GL_TEXTURE_MAG_FILTER, GL11C.GL_NEAREST);
        GL11C.glTexParameteri(GL11C.GL_TEXTURE_2D, GL11C.GL_TEXTURE_WRAP_S, GL12C.GL_CLAMP_TO_EDGE);
        GL11C.glTexParameteri(GL11C.GL_TEXTURE_2D, GL11C.GL_TEXTURE_WRAP_T, GL12C.GL_CLAMP_TO_EDGE);
    }

    int white() {
        return white;
    }

    int black() {
        return black;
    }

    int flatNormal() {
        return flatNormal;
    }

    /** Depth 1 everywhere: nothing drawn. */
    int farDepth() {
        return shadowDepth;
    }

    int shadowDepth() {
        return shadowDepth;
    }

    int shadowDepthCompare() {
        return shadowDepthCompare;
    }

    @Override
    public void close() {
        for (int id : new int[]{white, black, flatNormal, shadowDepth, shadowDepthCompare}) {
            GlStateManager._deleteTexture(id);
        }
    }
}
