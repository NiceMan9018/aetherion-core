package com.NiceMan9018.AetherionCore.aetherion_core.shader.target;

import com.mojang.blaze3d.platform.GlStateManager;
import java.nio.ByteBuffer;
import java.nio.IntBuffer;
import org.lwjgl.opengl.GL11C;
import org.lwjgl.opengl.GL12C;
import org.lwjgl.opengl.GL14C;
import org.lwjgl.opengl.GL20C;
import org.lwjgl.opengl.GL30C;
import org.lwjgl.opengl.GL33C;
import org.lwjgl.system.MemoryStack;

/**
 * The shadow pass's targets (Phase 4b.5d): {@code shadowtex0} (depth of everything that casts a
 * shadow), {@code shadowtex1} (the same before translucent terrain is drawn), and the
 * {@code shadowcolorN} the pack uses, all {@code resolution}² and single-buffered.
 * <p>
 * The maps filter as the pack's {@code Nearest}/{@code Mipmap} constants say, linear by default (IP.4);
 * {@code sampler2DShadow} reads go through {@link #compareSampler}, a sampler object with depth
 * comparison and the same filtering, so one texture serves both kinds of sampler. Render thread only.
 */
public final class ShadowTargets implements AutoCloseable {
    private static final int MAX_DRAW_BUFFERS = 8;

    private final ShadowSettings settings;
    private final int resolution;
    private final int[] depth = new int[2];
    private final int[] color = new int[ShadowSettings.MAX_COLORS];
    private final int drawFbo = GL30C.glGenFramebuffers();
    private final int copyFbo = GL30C.glGenFramebuffers();
    private final int[] compareSamplers = new int[2];
    private final int[] attached = new int[MAX_DRAW_BUFFERS];

    public ShadowTargets(ShadowSettings settings) {
        this.settings = settings;
        this.resolution = settings.resolution;
        for (int i = 0; i < 2; i++) {
            depth[i] = GL11C.glGenTextures();
            GlStateManager._bindTexture(depth[i]);
            try (PixelUnpack ignored = PixelUnpack.tight()) {
                GL11C.glTexImage2D(GL11C.GL_TEXTURE_2D, 0, GL30C.GL_DEPTH_COMPONENT32F, resolution, resolution, 0,
                        GL11C.GL_DEPTH_COMPONENT, GL11C.GL_FLOAT, (ByteBuffer) null);
            }
            parameters(settings.depthNearest[i], settings.depthMipmap[i]);
            // Depth reads as grey through sampler2D, as in OptiFine and Iris.
            GL11C.glTexParameteriv(GL11C.GL_TEXTURE_2D, GL33C.GL_TEXTURE_SWIZZLE_RGBA,
                    new int[]{GL11C.GL_RED, GL11C.GL_RED, GL11C.GL_RED, GL11C.GL_ONE});
        }
        for (int i = 0; i < ShadowSettings.MAX_COLORS; i++) {
            ShadowSettings.Color c = settings.colors[i];
            if (!c.used) {
                continue;
            }
            color[i] = GL11C.glGenTextures();
            GlStateManager._bindTexture(color[i]);
            TargetFormat f = c.format;
            try (PixelUnpack ignored = PixelUnpack.tight()) {
                GL11C.glTexImage2D(GL11C.GL_TEXTURE_2D, 0, f.internalFormat(), resolution, resolution, 0, f.format(), f.type(),
                        (ByteBuffer) null);
            }
            parameters(f.integer() || c.nearest, c.mipmap && !f.integer());
        }
        GlStateManager._bindTexture(0);

        GlStateManager._glBindFramebuffer(GL30C.GL_FRAMEBUFFER, drawFbo);
        GL30C.glFramebufferTexture2D(GL30C.GL_FRAMEBUFFER, GL30C.GL_DEPTH_ATTACHMENT, GL11C.GL_TEXTURE_2D, depth[0], 0);
        GlStateManager._glBindFramebuffer(GL30C.GL_FRAMEBUFFER, copyFbo);
        GL30C.glFramebufferTexture2D(GL30C.GL_FRAMEBUFFER, GL30C.GL_DEPTH_ATTACHMENT, GL11C.GL_TEXTURE_2D, depth[1], 0);
        GL11C.glDrawBuffer(GL11C.GL_NONE);
        GL11C.glReadBuffer(GL11C.GL_NONE);
        GlStateManager._glBindFramebuffer(GL30C.GL_FRAMEBUFFER, 0);
        java.util.Arrays.fill(attached, -1);

        for (int i = 0; i < 2; i++) {
            int sampler = GL33C.glGenSamplers();
            compareSamplers[i] = sampler;
            GL33C.glSamplerParameteri(sampler, GL11C.GL_TEXTURE_MIN_FILTER,
                    minFilter(settings.depthNearest[i], settings.depthMipmap[i]));
            GL33C.glSamplerParameteri(sampler, GL11C.GL_TEXTURE_MAG_FILTER,
                    settings.depthNearest[i] ? GL11C.GL_NEAREST : GL11C.GL_LINEAR);
            GL33C.glSamplerParameteri(sampler, GL11C.GL_TEXTURE_WRAP_S, GL12C.GL_CLAMP_TO_EDGE);
            GL33C.glSamplerParameteri(sampler, GL11C.GL_TEXTURE_WRAP_T, GL12C.GL_CLAMP_TO_EDGE);
            GL33C.glSamplerParameteri(sampler, GL14C.GL_TEXTURE_COMPARE_MODE, GL30C.GL_COMPARE_REF_TO_TEXTURE);
            GL33C.glSamplerParameteri(sampler, GL14C.GL_TEXTURE_COMPARE_FUNC, GL11C.GL_LEQUAL);
        }
        generateMipmaps(); // a mipmapped map is incomplete until it has its levels
    }

    private static int minFilter(boolean nearest, boolean mipmap) {
        if (mipmap) {
            return nearest ? GL11C.GL_NEAREST_MIPMAP_NEAREST : GL11C.GL_LINEAR_MIPMAP_LINEAR;
        }
        return nearest ? GL11C.GL_NEAREST : GL11C.GL_LINEAR;
    }

    /** After the shadow pass: the lower levels of the maps the pack wants mipmapped. */
    public void generateMipmaps() {
        boolean any = false;
        for (int i = 0; i < 2; i++) {
            if (settings.depthMipmap[i]) {
                GlStateManager._bindTexture(depth[i]);
                GL30C.glGenerateMipmap(GL11C.GL_TEXTURE_2D);
                any = true;
            }
        }
        for (int i = 0; i < ShadowSettings.MAX_COLORS; i++) {
            if (color[i] != 0 && settings.colors[i].mipmap && !settings.colors[i].format.integer()) {
                GlStateManager._bindTexture(color[i]);
                GL30C.glGenerateMipmap(GL11C.GL_TEXTURE_2D);
                any = true;
            }
        }
        if (any) {
            GlStateManager._bindTexture(0);
        }
    }

    private static void parameters(boolean nearest, boolean mipmap) {
        GL11C.glTexParameteri(GL11C.GL_TEXTURE_2D, GL11C.GL_TEXTURE_MIN_FILTER, minFilter(nearest, mipmap));
        GL11C.glTexParameteri(GL11C.GL_TEXTURE_2D, GL11C.GL_TEXTURE_MAG_FILTER,
                nearest ? GL11C.GL_NEAREST : GL11C.GL_LINEAR);
        GL11C.glTexParameteri(GL11C.GL_TEXTURE_2D, GL11C.GL_TEXTURE_WRAP_S, GL12C.GL_CLAMP_TO_EDGE);
        GL11C.glTexParameteri(GL11C.GL_TEXTURE_2D, GL11C.GL_TEXTURE_WRAP_T, GL12C.GL_CLAMP_TO_EDGE);
    }

    public ShadowSettings settings() {
        return settings;
    }

    public int resolution() {
        return resolution;
    }

    /** Start of the shadow pass: depth to 1, the shadow colours that clear to their clear colour. */
    public void beginFrame() {
        GlStateManager._glBindFramebuffer(GL30C.GL_FRAMEBUFFER, drawFbo);
        GL11C.glViewport(0, 0, resolution, resolution);
        for (int i = 0; i < ShadowSettings.MAX_COLORS; i++) {
            ShadowSettings.Color c = settings.colors[i];
            if (color[i] == 0 || !c.clear) {
                continue;
            }
            attach(0, color[i]);
            GL20C.glDrawBuffers(GL30C.GL_COLOR_ATTACHMENT0);
            if (c.format.integer()) {
                GL30C.glClearBufferuiv(GL11C.GL_COLOR, 0, new int[]{0, 0, 0, 0});
            } else {
                GL30C.glClearBufferfv(GL11C.GL_COLOR, 0, c.clearColor);
            }
        }
        GlStateManager._depthMask(true);
        GL30C.glClearBufferfv(GL11C.GL_DEPTH, 0, new float[]{1.0F});
    }

    /** Binds the framebuffer for a shadow program writing {@code drawTargets} (shadowcolor numbers). */
    public void bindForDraw(int[] drawTargets) {
        if (!com.NiceMan9018.AetherionCore.aetherion_core.shader.pipeline.FramebufferBinding.isBound(drawFbo)) {
            GlStateManager._glBindFramebuffer(GL30C.GL_FRAMEBUFFER, drawFbo);
        }
        int count = Math.min(drawTargets.length, MAX_DRAW_BUFFERS);
        boolean changed = false;
        for (int i = 0; i < MAX_DRAW_BUFFERS; i++) {
            int target = i < count ? drawTargets[i] : -1;
            int texture = target >= 0 && target < ShadowSettings.MAX_COLORS ? color[target] : 0;
            if (attached[i] != texture) {
                attach(i, texture);
                changed = true;
            }
        }
        if (changed) {
            try (MemoryStack stack = MemoryStack.stackPush()) {
                IntBuffer buffers = stack.mallocInt(Math.max(1, count));
                buffers.put(0, GL11C.GL_NONE);
                for (int i = 0; i < count; i++) {
                    buffers.put(i, attached[i] != 0 ? GL30C.GL_COLOR_ATTACHMENT0 + i : GL11C.GL_NONE);
                }
                GL20C.glDrawBuffers(buffers);
            }
        }
        GL11C.glViewport(0, 0, resolution, resolution);
    }

    /** The framebuffer {@link #bindForDraw} binds. */
    public int framebuffer() {
        return drawFbo;
    }

    private void attach(int slot, int texture) {
        GL30C.glFramebufferTexture2D(GL30C.GL_FRAMEBUFFER, GL30C.GL_COLOR_ATTACHMENT0 + slot, GL11C.GL_TEXTURE_2D,
                texture, 0);
        attached[slot] = texture;
    }

    /** After the opaque layers: shadowtex1 = shadowtex0, so it has no translucent geometry. */
    public void copyOpaqueDepth() {
        GlStateManager._glBindFramebuffer(GL30C.GL_READ_FRAMEBUFFER, drawFbo);
        GlStateManager._glBindFramebuffer(GL30C.GL_DRAW_FRAMEBUFFER, copyFbo);
        GL30C.glBlitFramebuffer(0, 0, resolution, resolution, 0, 0, resolution, resolution, GL11C.GL_DEPTH_BUFFER_BIT,
                GL11C.GL_NEAREST);
        GlStateManager._glBindFramebuffer(GL30C.GL_FRAMEBUFFER, 0);
    }

    public int depthTexture(int index) {
        return depth[index];
    }

    /** Texture of shadowcolor{@code index}, or 0 when the pack does not use it. */
    public int colorTexture(int index) {
        return index >= 0 && index < ShadowSettings.MAX_COLORS ? color[index] : 0;
    }

    /** The comparison sampler of shadowtex{@code index}. */
    public int compareSampler(int index) {
        return compareSamplers[index];
    }

    @Override
    public void close() {
        GlStateManager._deleteTextures(depth);
        for (int texture : color) {
            if (texture != 0) {
                GlStateManager._deleteTexture(texture);
            }
        }
        com.NiceMan9018.AetherionCore.aetherion_core.shader.pipeline.FramebufferBinding.delete(drawFbo);
        com.NiceMan9018.AetherionCore.aetherion_core.shader.pipeline.FramebufferBinding.delete(copyFbo);
        for (int sampler : compareSamplers) {
            GL33C.glDeleteSamplers(sampler);
        }
    }
}
