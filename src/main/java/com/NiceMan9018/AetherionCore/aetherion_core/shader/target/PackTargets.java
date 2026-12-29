package com.NiceMan9018.AetherionCore.aetherion_core.shader.target;

import com.mojang.blaze3d.platform.GlStateManager;
import java.nio.ByteBuffer;
import java.util.Random;
import org.lwjgl.opengl.GL11C;
import org.lwjgl.opengl.GL12C;
import org.lwjgl.opengl.GL14C;
import org.lwjgl.opengl.GL30C;
import org.lwjgl.system.MemoryUtil;

/**
 * The GL textures behind a pack's targets, at screen size (render thread only):
 * <ul>
 *   <li>{@code colortex0–15}: two textures each. Passes sample the read side and draw into the
 *       write side; after a pass the targets it wrote swap sides ("flip"). Every frame starts with
 *       read = texture 0.</li>
 *   <li>{@code depthtex0–2}: 0 = everything, 1 = before translucents, 2 = before translucents and
 *       hand. 1 and 2 are copies of the main depth buffer (same internal format, so a depth blit is
 *       allowed); 0 is the main depth texture itself once the world is complete ({@link #wholeDepth})
 *       and until then the same picture as 1. 2 is copied only for a pack that samples it.</li>
 *   <li>{@code noisetex}: random RGB, repeat-wrapped, fixed seed.</li>
 *   <li>{@code aetherion_dimension}: R8UI, 0 for the player's world, the portal's stencil bit
 *       (1–7) where a secondary world shows.</li>
 * </ul>
 * Only used colour targets are allocated.
 */
public final class PackTargets implements AutoCloseable {
    public static final int DEPTH_TEXTURES = 3;

    private final TargetSettings settings;
    private final int[][] color = new int[TargetSettings.MAX_COLOR_TARGETS][];
    private final int[] readSide = new int[TargetSettings.MAX_COLOR_TARGETS];
    private final int[] depth = new int[DEPTH_TEXTURES];
    private int depthFormat;
    private final int noise;
    private final int dimensionFlag;
    /** Scratch framebuffers for clears, copies and blits. */
    private final int readFbo;
    private final int drawFbo;
    private int width;
    private int height;

    public PackTargets(TargetSettings settings) {
        this.settings = settings;
        noise = createNoise(settings.noiseResolution());
        dimensionFlag = GL11C.glGenTextures();
        readFbo = GL30C.glGenFramebuffers();
        drawFbo = GL30C.glGenFramebuffers();
    }

    public TargetSettings settings() {
        return settings;
    }

    public int width() {
        return width;
    }

    public int height() {
        return height;
    }

    /** (Re)allocates for the screen size and the main depth format. Returns true if anything changed. */
    public boolean resize(int screenWidth, int screenHeight, int mainDepthFormat) {
        if (screenWidth == width && screenHeight == height && mainDepthFormat == depthFormat) {
            return false;
        }
        width = screenWidth;
        height = screenHeight;
        depthFormat = mainDepthFormat;
        for (int i = 0; i < TargetSettings.MAX_COLOR_TARGETS; i++) {
            TargetSettings.Color c = settings.color(i);
            if (!c.used) {
                continue;
            }
            if (color[i] == null) {
                color[i] = new int[]{GL11C.glGenTextures(), GL11C.glGenTextures()};
            }
            for (int texture : color[i]) {
                allocateColor(texture, c, c.width(width), c.height(height));
            }
        }
        noHandCopied = false;
        for (int i = 1; i < DEPTH_TEXTURES; i++) {
            if (depth[i] == 0) {
                depth[i] = GL11C.glGenTextures();
            }
            bind(depth[i]);
            boolean stencil = mainDepthFormat == GL30C.GL_DEPTH32F_STENCIL8 || mainDepthFormat == GL30C.GL_DEPTH24_STENCIL8;
            try (PixelUnpack ignored = PixelUnpack.tight()) {
                GL11C.glTexImage2D(GL11C.GL_TEXTURE_2D, 0, mainDepthFormat, width, height, 0,
                        stencil ? GL30C.GL_DEPTH_STENCIL : GL11C.GL_DEPTH_COMPONENT,
                        mainDepthFormat == GL30C.GL_DEPTH32F_STENCIL8 ? GL30C.GL_FLOAT_32_UNSIGNED_INT_24_8_REV
                                : stencil ? GL30C.GL_UNSIGNED_INT_24_8 : GL11C.GL_FLOAT, (ByteBuffer) null);
            }
            nearestClamp();
            GL11C.glTexParameteri(GL11C.GL_TEXTURE_2D, GL14C.GL_TEXTURE_COMPARE_MODE, GL11C.GL_NONE);
        }
        bind(dimensionFlag);
        try (PixelUnpack ignored = PixelUnpack.tight()) {
            GL11C.glTexImage2D(GL11C.GL_TEXTURE_2D, 0, GL30C.GL_R8UI, width, height, 0, GL30C.GL_RED_INTEGER,
                    GL11C.GL_UNSIGNED_BYTE, (ByteBuffer) null);
        }
        nearestClamp();
        bind(0);
        return true;
    }

    private void allocateColor(int texture, TargetSettings.Color c, int w, int h) {
        bind(texture);
        TargetFormat f = c.format;
        int levels = c.mipmap && !f.integer() ? 1 + (int) Math.floor(Math.log(Math.max(w, h)) / Math.log(2)) : 1;
        int lw = w;
        int lh = h;
        for (int level = 0; level < levels; level++) {
            try (PixelUnpack ignored = PixelUnpack.tight()) {
                GL11C.glTexImage2D(GL11C.GL_TEXTURE_2D, level, f.internalFormat(), lw, lh, 0, f.format(), f.type(),
                        (ByteBuffer) null);
            }
            lw = Math.max(1, lw / 2);
            lh = Math.max(1, lh / 2);
        }
        GL11C.glTexParameteri(GL11C.GL_TEXTURE_2D, GL12C.GL_TEXTURE_MAX_LEVEL, levels - 1);
        int min = f.integer() ? GL11C.GL_NEAREST : GL11C.GL_LINEAR; // mipmaps only once generated: generateMipmaps
        GL11C.glTexParameteri(GL11C.GL_TEXTURE_2D, GL11C.GL_TEXTURE_MIN_FILTER, min);
        GL11C.glTexParameteri(GL11C.GL_TEXTURE_2D, GL11C.GL_TEXTURE_MAG_FILTER, f.integer() ? GL11C.GL_NEAREST : GL11C.GL_LINEAR);
        GL11C.glTexParameteri(GL11C.GL_TEXTURE_2D, GL11C.GL_TEXTURE_WRAP_S, GL12C.GL_CLAMP_TO_EDGE);
        GL11C.glTexParameteri(GL11C.GL_TEXTURE_2D, GL11C.GL_TEXTURE_WRAP_T, GL12C.GL_CLAMP_TO_EDGE);
    }

    private static int createNoise(int size) {
        int texture = GL11C.glGenTextures();
        ByteBuffer data = MemoryUtil.memAlloc(size * size * 3);
        try {
            Random random = new Random(0x5EED_A37EL);
            for (int i = 0; i < size * size * 3; i++) {
                data.put(i, (byte) random.nextInt(256));
            }
            bind(texture);
            try (PixelUnpack ignored = PixelUnpack.tight()) {
                GL11C.glTexImage2D(GL11C.GL_TEXTURE_2D, 0, GL11C.GL_RGB8, size, size, 0, GL11C.GL_RGB, GL11C.GL_UNSIGNED_BYTE, data);
            }
            GL11C.glTexParameteri(GL11C.GL_TEXTURE_2D, GL11C.GL_TEXTURE_MIN_FILTER, GL11C.GL_LINEAR);
            GL11C.glTexParameteri(GL11C.GL_TEXTURE_2D, GL11C.GL_TEXTURE_MAG_FILTER, GL11C.GL_LINEAR);
            GL11C.glTexParameteri(GL11C.GL_TEXTURE_2D, GL11C.GL_TEXTURE_WRAP_S, GL11C.GL_REPEAT);
            GL11C.glTexParameteri(GL11C.GL_TEXTURE_2D, GL11C.GL_TEXTURE_WRAP_T, GL11C.GL_REPEAT);
            bind(0);
        } finally {
            MemoryUtil.memFree(data);
        }
        return texture;
    }

    private static void nearestClamp() {
        GL11C.glTexParameteri(GL11C.GL_TEXTURE_2D, GL11C.GL_TEXTURE_MIN_FILTER, GL11C.GL_NEAREST);
        GL11C.glTexParameteri(GL11C.GL_TEXTURE_2D, GL11C.GL_TEXTURE_MAG_FILTER, GL11C.GL_NEAREST);
        GL11C.glTexParameteri(GL11C.GL_TEXTURE_2D, GL11C.GL_TEXTURE_WRAP_S, GL12C.GL_CLAMP_TO_EDGE);
        GL11C.glTexParameteri(GL11C.GL_TEXTURE_2D, GL11C.GL_TEXTURE_WRAP_T, GL12C.GL_CLAMP_TO_EDGE);
    }

    /** Binds through GlStateManager so vanilla's texture cache stays right. */
    private static void bind(int texture) {
        GlStateManager._bindTexture(texture);
    }

    // ---- per frame -----------------------------------------------------------------------------

    /** Start of frame: read side = texture 0 everywhere, and clear the targets that clear. */
    /**
     * Clears the targets for a new frame. colortex0 without its own clear colour gets the fog colour,
     * as vanilla clears its framebuffer: what no geometry covers (below the sky disk at the horizon)
     * shows fog, not black.
     */
    public void beginFrame(float[] fogColor) {
        GlStateManager._glBindFramebuffer(GL30C.GL_FRAMEBUFFER, drawFbo);
        for (int i = 0; i < TargetSettings.MAX_COLOR_TARGETS; i++) {
            readSide[i] = 0;
            TargetSettings.Color c = settings.color(i);
            if (color[i] == null || !c.clear) {
                continue;
            }
            for (int side = 0; side < 2; side++) {
                GL30C.glFramebufferTexture2D(GL30C.GL_FRAMEBUFFER, GL30C.GL_COLOR_ATTACHMENT0, GL11C.GL_TEXTURE_2D,
                        color[i][side], 0);
                GL11C.glViewport(0, 0, c.width(width), c.height(height));
                if (c.format.integer()) {
                    GL30C.glClearBufferuiv(GL11C.GL_COLOR, 0, new int[]{0, 0, 0, 0});
                } else {
                    GL30C.glClearBufferfv(GL11C.GL_COLOR, 0, i == 0 && !c.explicitClearColor ? fogColor : c.clearColor);
                }
            }
        }
        GL30C.glFramebufferTexture2D(GL30C.GL_FRAMEBUFFER, GL30C.GL_COLOR_ATTACHMENT0, GL11C.GL_TEXTURE_2D,
                dimensionFlag, 0);
        GL11C.glViewport(0, 0, width, height);
        GL30C.glClearBufferuiv(GL11C.GL_COLOR, 0, new int[]{0, 0, 0, 0});
        GL30C.glFramebufferTexture2D(GL30C.GL_FRAMEBUFFER, GL30C.GL_COLOR_ATTACHMENT0, GL11C.GL_TEXTURE_2D, 0, 0);
    }

    /**
     * End of frame: every frame starts reading side 0 ({@link #beginFrame}), so a target the pack
     * keeps between frames ({@code colortexNClear = false}) that ends the frame on side 1 has side 1
     * copied to side 0, as Iris does after its final pass. Without this the next frame read what was
     * on side 0 before (for a target written once a frame, never updated): Complementary's TAA
     * history (colortex2) was always empty, so its dithered shadows, AO and clouds shimmered.
     * A target in {@link #swapOnCarry} trades its two textures instead, which costs nothing.
     */
    public void carryOver() {
        boolean copied = false;
        for (int i = 0; i < TargetSettings.MAX_COLOR_TARGETS; i++) {
            TargetSettings.Color c = settings.color(i);
            if (color[i] == null || c.clear || readSide[i] == 0) {
                continue;
            }
            if (swapOnCarry[i] && !carryByCopyForTest) {
                int first = color[i][0];
                color[i][0] = color[i][1];
                color[i][1] = first;
                readSide[i] = 0;
                carrySwaps++;
                continue;
            }
            carryCopies++;
            GlStateManager._glBindFramebuffer(GL30C.GL_READ_FRAMEBUFFER, readFbo);
            GL30C.glFramebufferTexture2D(GL30C.GL_READ_FRAMEBUFFER, GL30C.GL_COLOR_ATTACHMENT0, GL11C.GL_TEXTURE_2D,
                    color[i][1], 0);
            GlStateManager._glBindFramebuffer(GL30C.GL_DRAW_FRAMEBUFFER, drawFbo);
            GL30C.glFramebufferTexture2D(GL30C.GL_DRAW_FRAMEBUFFER, GL30C.GL_COLOR_ATTACHMENT0, GL11C.GL_TEXTURE_2D,
                    color[i][0], 0);
            int w = c.width(width);
            int h = c.height(height);
            GL30C.glBlitFramebuffer(0, 0, w, h, 0, 0, w, h, GL11C.GL_COLOR_BUFFER_BIT, GL11C.GL_NEAREST);
            readSide[i] = 0;
            copied = true;
        }
        if (copied) { // detach from our own framebuffers only: the caller's (main) stays as it was
            GL30C.glFramebufferTexture2D(GL30C.GL_DRAW_FRAMEBUFFER, GL30C.GL_COLOR_ATTACHMENT0, GL11C.GL_TEXTURE_2D, 0, 0);
            GL30C.glFramebufferTexture2D(GL30C.GL_READ_FRAMEBUFFER, GL30C.GL_COLOR_ATTACHMENT0, GL11C.GL_TEXTURE_2D, 0, 0);
        }
    }

    /**
     * Targets whose write side is always drawn over completely before anything reads it. For those it does
     * not matter that side 1 then holds an older picture than the copy would have left there.
     */
    public final boolean[] swapOnCarry = new boolean[TargetSettings.MAX_COLOR_TARGETS];
    /** Self-test: every kept target is copied, as before 2026-12-25. */
    public static volatile boolean carryByCopyForTest;
    /** Targets carried over by swapping and by copying since the pipeline was built (self-test). */
    public int carrySwaps;
    public int carryCopies;

    public boolean has(int target) {
        return color[target] != null;
    }

    public int readTexture(int target) {
        return color[target][readSide[target]];
    }

    public int writeTexture(int target) {
        return color[target][1 - readSide[target]];
    }

    public void flip(int target) {
        readSide[target] ^= 1;
    }

    /** Distant Horizons' depth ({@code dhDepthTex}, IP.6), owned by the pass that draws it; 0 = none. */
    public int dhDepthTexture;
    /** The same without DH's water ({@code dhDepthTex1}). */
    public int dhSolidDepthTexture;
    /**
     * Depth 1 in the size of the targets, for a program that samples {@code dhDepthTex} while nothing draws
     * it: packs read it with texelFetch, which gives 0 outside a 1x1 texture. Made on the first request.
     */
    private int farDepth;
    private boolean farDepthWanted;
    private int farDepthWidth;
    private int farDepthHeight;

    /** The texture for {@code dhDepthTex<index>}, or 0 until the next frame made one. */
    public int dhDepth(int index) {
        int drawn = index == 0 ? dhDepthTexture : dhSolidDepthTexture;
        if (drawn != 0) {
            return drawn;
        }
        farDepthWanted = true;
        return farDepth;
    }

    /** Between frames, with no other texture bound that matters: makes what {@link #dhDepth} asked for. */
    public void prepareDhDepth() {
        if (!farDepthWanted || dhDepthTexture != 0 || farDepth != 0 && farDepthWidth == width && farDepthHeight == height) {
            return;
        }
        if (farDepth == 0) {
            farDepth = GL11C.glGenTextures();
        }
        farDepthWidth = width;
        farDepthHeight = height;
        java.nio.FloatBuffer ones = org.lwjgl.system.MemoryUtil.memAllocFloat(width * height);
        try (PixelUnpack ignored = PixelUnpack.tight()) {
            for (int i = 0; i < width * height; i++) {
                ones.put(i, 1.0F);
            }
            bind(farDepth);
            GL11C.glTexImage2D(GL11C.GL_TEXTURE_2D, 0, GL30C.GL_DEPTH_COMPONENT32F, width, height, 0,
                    GL11C.GL_DEPTH_COMPONENT, GL11C.GL_FLOAT, ones);
            nearestClamp();
            bind(0);
        } finally {
            org.lwjgl.system.MemoryUtil.memFree(ones);
        }
    }

    /** The main depth texture from the end of the world to the end of the frame, for {@code depthtex0}; else 0. */
    public int wholeDepth;
    private boolean noHandWanted;
    private boolean noHandCopied;
    /** Depth copies since the pipeline was built (self-test). */
    public int depthCopies;

    public int depthTexture(int index) {
        if (index == 0 && wholeDepth != 0) {
            return wholeDepth;
        }
        if (index == 2) {
            noHandWanted = true;
            if (noHandCopied) {
                return depth[2];
            }
        }
        return depth[1];
    }

    /** Whether a program has sampled {@code depthtex2}: only then is it copied, from the next frame on. */
    public boolean noHandDepthWanted() {
        return noHandWanted;
    }

    public int noiseTexture() {
        return noise;
    }

    public int dimensionFlagTexture() {
        return dimensionFlag;
    }

    /** Copies a framebuffer's colour into the read side of {@code target} (scaled if sizes differ). */
    public void copyColorIn(int sourceFbo, int sourceWidth, int sourceHeight, int target) {
        TargetSettings.Color c = settings.color(target);
        GlStateManager._glBindFramebuffer(GL30C.GL_READ_FRAMEBUFFER, sourceFbo);
        GlStateManager._glBindFramebuffer(GL30C.GL_DRAW_FRAMEBUFFER, drawFbo);
        GL30C.glFramebufferTexture2D(GL30C.GL_DRAW_FRAMEBUFFER, GL30C.GL_COLOR_ATTACHMENT0, GL11C.GL_TEXTURE_2D,
                readTexture(target), 0);
        GL30C.glBlitFramebuffer(0, 0, sourceWidth, sourceHeight, 0, 0, c.width(width), c.height(height),
                GL11C.GL_COLOR_BUFFER_BIT, GL11C.GL_LINEAR);
    }

    /** Copies the read side of {@code target} into a framebuffer's colour. */
    public void copyColorOut(int target, int destinationFbo, int destinationWidth, int destinationHeight) {
        TargetSettings.Color c = settings.color(target);
        GlStateManager._glBindFramebuffer(GL30C.GL_READ_FRAMEBUFFER, readFbo);
        GL30C.glFramebufferTexture2D(GL30C.GL_READ_FRAMEBUFFER, GL30C.GL_COLOR_ATTACHMENT0, GL11C.GL_TEXTURE_2D,
                readTexture(target), 0);
        GlStateManager._glBindFramebuffer(GL30C.GL_DRAW_FRAMEBUFFER, destinationFbo);
        GL30C.glBlitFramebuffer(0, 0, c.width(width), c.height(height), 0, 0, destinationWidth, destinationHeight,
                GL11C.GL_COLOR_BUFFER_BIT, GL11C.GL_LINEAR);
    }

    /** Copies a framebuffer's depth into {@code depthtex<index>} (formats match, sizes match). */
    public void copyDepthIn(int sourceFbo, int index) {
        depthCopies++;
        noHandCopied |= index == 2;
        GlStateManager._glBindFramebuffer(GL30C.GL_READ_FRAMEBUFFER, sourceFbo);
        GlStateManager._glBindFramebuffer(GL30C.GL_DRAW_FRAMEBUFFER, drawFbo);
        boolean stencil = depthFormat == GL30C.GL_DEPTH32F_STENCIL8 || depthFormat == GL30C.GL_DEPTH24_STENCIL8;
        int attachment = stencil ? GL30C.GL_DEPTH_STENCIL_ATTACHMENT : GL30C.GL_DEPTH_ATTACHMENT;
        // Depth only: no colour attachment and no draw buffer, so the framebuffer is complete on GL 3.3.
        GL30C.glFramebufferTexture2D(GL30C.GL_DRAW_FRAMEBUFFER, GL30C.GL_COLOR_ATTACHMENT0, GL11C.GL_TEXTURE_2D, 0, 0);
        GL11C.glDrawBuffer(GL11C.GL_NONE);
        GL30C.glFramebufferTexture2D(GL30C.GL_DRAW_FRAMEBUFFER, attachment, GL11C.GL_TEXTURE_2D, depth[index], 0);
        GL30C.glBlitFramebuffer(0, 0, width, height, 0, 0, width, height, GL11C.GL_DEPTH_BUFFER_BIT, GL11C.GL_NEAREST);
        GL30C.glFramebufferTexture2D(GL30C.GL_DRAW_FRAMEBUFFER, attachment, GL11C.GL_TEXTURE_2D, 0, 0);
        GL11C.glDrawBuffer(GL30C.GL_COLOR_ATTACHMENT0);
    }

    /**
     * Regenerates mipmaps of the read side of a target (before a pass samples it). From here to the end of
     * the frame the texture is sampled with them, as in Iris; before, and in the next frame's geometry, a
     * plain lookup must not pick a level left from an older picture (B17: Bliss's water).
     */
    public void generateMipmaps(int target) {
        bind(readTexture(target));
        GL30C.glGenerateMipmap(GL11C.GL_TEXTURE_2D);
        if (!settings.color(target).format.integer()) {
            GL11C.glTexParameteri(GL11C.GL_TEXTURE_2D, GL11C.GL_TEXTURE_MIN_FILTER, GL11C.GL_LINEAR_MIPMAP_LINEAR);
            mipmapped = true;
        }
        bind(0);
    }

    private boolean mipmapped;

    /** End of frame: back to plain filtering. */
    public void resetMipmapFilters() {
        if (!mipmapped) {
            return;
        }
        mipmapped = false;
        for (int i = 0; i < TargetSettings.MAX_COLOR_TARGETS; i++) {
            if (color[i] == null || !settings.color(i).mipmap || settings.color(i).format.integer()) {
                continue;
            }
            for (int texture : color[i]) {
                bind(texture);
                GL11C.glTexParameteri(GL11C.GL_TEXTURE_2D, GL11C.GL_TEXTURE_MIN_FILTER, GL11C.GL_LINEAR);
            }
        }
        bind(0);
    }

    /** Colour textures that would be sampled with mipmaps right now (self-test: none between frames). */
    public int mipmapFilteredTextures() {
        int count = 0;
        for (int[] pair : color) {
            if (pair == null) {
                continue;
            }
            for (int texture : pair) {
                bind(texture);
                int min = GL11C.glGetTexParameteri(GL11C.GL_TEXTURE_2D, GL11C.GL_TEXTURE_MIN_FILTER);
                count += min == GL11C.GL_LINEAR || min == GL11C.GL_NEAREST ? 0 : 1;
            }
        }
        bind(0);
        return count;
    }

    /**
     * Textures are deleted through GlStateManager everywhere in the pack pipeline: it forgets which units they
     * were on. Deleted behind its back, a new texture that got the same id counted as bound already and its
     * unit stayed empty (B4: no depth in Complementary's End after the pack was rebuilt there).
     */
    @Override
    public void close() {
        if (farDepth != 0) {
            GlStateManager._deleteTexture(farDepth);
            farDepth = 0;
        }
        for (int[] pair : color) {
            if (pair != null) {
                GlStateManager._deleteTextures(pair);
            }
        }
        for (int texture : depth) {
            if (texture != 0) {
                GlStateManager._deleteTexture(texture);
            }
        }
        GlStateManager._deleteTexture(noise);
        GlStateManager._deleteTexture(dimensionFlag);
        com.NiceMan9018.AetherionCore.aetherion_core.shader.pipeline.FramebufferBinding.delete(readFbo);
        com.NiceMan9018.AetherionCore.aetherion_core.shader.pipeline.FramebufferBinding.delete(drawFbo);
    }
}
