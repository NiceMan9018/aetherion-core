package com.NiceMan9018.AetherionCore.aetherion_core.shader.pipeline;

import com.NiceMan9018.AetherionCore.aetherion_core.shader.pack.PackImages;
import com.NiceMan9018.AetherionCore.aetherion_core.shader.target.PixelUnpack;
import com.NiceMan9018.AetherionCore.aetherion_core.shader.target.TargetFormat;
import com.mojang.logging.LogUtils;
import java.nio.ByteBuffer;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL11C;
import org.lwjgl.opengl.GL12C;
import org.lwjgl.opengl.GL42C;
import org.lwjgl.opengl.GL44C;
import org.slf4j.Logger;

/**
 * The GL side of a pack's {@link PackImages} (custom images): one texture per declared image, made
 * when the pipeline is built, emptied at the start of every frame when the pack asked for it, and
 * remade at the new size when a screen-relative image's screen changes. Programs reach an image
 * through its image uniform ({@code glBindImageTexture}) or its sampler; both are found by name in
 * {@link ProgramBindings}. Needs GL 4.3 and texture clearing ({@link #supported}). Render thread only.
 */
final class PackImageSet implements AutoCloseable {
    private static final Logger LOGGER = LogUtils.getLogger();
    static final PackImageSet NONE = new PackImageSet();

    private final PackImages declared;
    private final int[] ids;
    private final int[] targets;
    private final TargetFormat[] formats;
    private int screenWidth = -1;
    private int screenHeight = -1;
    /** Frames whose images were cleared (self-test). */
    int clears;

    private PackImageSet() {
        declared = PackImages.NONE;
        ids = new int[0];
        targets = new int[0];
        formats = new TargetFormat[0];
    }

    PackImageSet(PackImages images, String packName) {
        declared = images;
        int n = images.all().size();
        ids = new int[n];
        targets = new int[n];
        formats = new TargetFormat[n];
        for (int i = 0; i < n; i++) {
            PackImages.Image image = images.all().get(i);
            formats[i] = TargetFormat.byName(image.internalFormat());
            targets[i] = switch (image.dimensions()) {
                case 1 -> GL11C.GL_TEXTURE_1D;
                case 3 -> GL12C.GL_TEXTURE_3D;
                default -> GL11C.GL_TEXTURE_2D;
            };
            if (formats[i] == null) {
                LOGGER.warn("[{}] image {}: format {} has no GL format; left out", packName, image.name(),
                        image.internalFormat());
            }
        }
    }

    /** Whether this context can hold custom images: compute shaders and image load/store (4.3) and glClearTexImage (4.4). */
    static boolean supported() {
        var caps = GL.getCapabilities();
        return caps.OpenGL43 && (caps.OpenGL44 || caps.GL_ARB_clear_texture);
    }

    boolean isEmpty() {
        return ids.length == 0;
    }

    PackImages declared() {
        return declared;
    }

    /** (Re)makes the images for this screen size: all of them the first time, the relative ones when it changed. */
    void resize(int width, int height) {
        if (width == screenWidth && height == screenHeight) {
            return;
        }
        boolean first = screenWidth < 0;
        screenWidth = width;
        screenHeight = height;
        for (int i = 0; i < ids.length; i++) {
            PackImages.Image image = declared.all().get(i);
            if (formats[i] == null || !first && !image.relative()) {
                continue;
            }
            if (ids[i] != 0) {
                com.mojang.blaze3d.platform.GlStateManager._deleteTexture(ids[i]);
            }
            ids[i] = create(i, image, width, height);
        }
    }

    private int create(int index, PackImages.Image image, int screenWidth, int screenHeight) {
        TargetFormat format = formats[index];
        int target = targets[index];
        int id = GL11C.glGenTextures();
        int previous = GL11C.glGetInteger(binding(target));
        GL11C.glBindTexture(target, id);
        int filter = format.integer() ? GL11C.GL_NEAREST : GL11C.GL_LINEAR;
        GL11C.glTexParameteri(target, GL11C.GL_TEXTURE_MIN_FILTER, filter);
        GL11C.glTexParameteri(target, GL11C.GL_TEXTURE_MAG_FILTER, filter);
        GL11C.glTexParameteri(target, GL11C.GL_TEXTURE_WRAP_S, GL12C.GL_CLAMP_TO_EDGE);
        GL11C.glTexParameteri(target, GL11C.GL_TEXTURE_WRAP_T, GL12C.GL_CLAMP_TO_EDGE);
        GL11C.glTexParameteri(target, GL12C.GL_TEXTURE_WRAP_R, GL12C.GL_CLAMP_TO_EDGE);
        GL11C.glTexParameteri(target, GL12C.GL_TEXTURE_MAX_LEVEL, 0);
        int width = image.width(screenWidth);
        int height = image.height(screenHeight);
        try (PixelUnpack ignored = PixelUnpack.tight()) {
            switch (image.dimensions()) {
                case 1 -> GL11C.glTexImage1D(target, 0, format.internalFormat(), width, 0, format.format(), format.type(),
                        (ByteBuffer) null);
                case 3 -> GL12C.glTexImage3D(target, 0, format.internalFormat(), width, height, image.depth(), 0,
                        format.format(), format.type(), (ByteBuffer) null);
                default -> GL11C.glTexImage2D(target, 0, format.internalFormat(), width, height, 0, format.format(),
                        format.type(), (ByteBuffer) null);
            }
        }
        GL11C.glBindTexture(target, previous);
        // Fresh storage is undefined: start from zero, as the pack expects.
        GL44C.glClearTexImage(id, 0, format.format(), format.type(), (ByteBuffer) null);
        return id;
    }

    private static int binding(int target) {
        return switch (target) {
            case GL11C.GL_TEXTURE_1D -> GL11C.GL_TEXTURE_BINDING_1D;
            case GL12C.GL_TEXTURE_3D -> GL12C.GL_TEXTURE_BINDING_3D;
            default -> GL11C.GL_TEXTURE_BINDING_2D;
        };
    }

    /** Start of a frame: empties the images declared with {@code clear = true}. */
    void clearForFrame() {
        boolean any = false;
        for (int i = 0; i < ids.length; i++) {
            if (ids[i] != 0 && declared.all().get(i).clear()) {
                GL44C.glClearTexImage(ids[i], 0, formats[i].format(), formats[i].type(), (ByteBuffer) null);
                any = true;
            }
        }
        if (any) {
            clears++;
        }
    }

    int texture(int index) {
        return index >= 0 && index < ids.length ? ids[index] : 0;
    }

    /** GL_TEXTURE_1D, _2D or _3D. */
    int target(int index) {
        return targets[index];
    }

    /** Binds image {@code index} to image unit {@code unit} for reading and writing, all layers. */
    void bindImage(int index, int unit) {
        int id = texture(index);
        if (id == 0) {
            GL42C.glBindImageTexture(unit, 0, 0, false, 0, GL42C.GL_READ_WRITE, GL42C.GL_R32UI);
            return;
        }
        GL42C.glBindImageTexture(unit, id, 0, targets[index] == GL12C.GL_TEXTURE_3D, 0, GL42C.GL_READ_WRITE,
                formats[index].internalFormat());
    }

    /** Self-test: the texels of a single-channel unsigned integer image (R32UI), level 0; null if there is none. */
    @javax.annotation.Nullable
    int[] readUints(String name) {
        int index = declared.indexOfImage(name);
        if (index < 0 || ids[index] == 0) {
            return null;
        }
        PackImages.Image image = declared.all().get(index);
        int count = image.width(screenWidth) * Math.max(1, image.height(screenHeight)) * Math.max(1, image.depth());
        int[] out = new int[count];
        int target = targets[index];
        int previous = GL11C.glGetInteger(binding(target));
        GL11C.glBindTexture(target, ids[index]);
        GL11C.glPixelStorei(GL11C.GL_PACK_ALIGNMENT, 4);
        GL11C.glGetTexImage(target, 0, org.lwjgl.opengl.GL30C.GL_RED_INTEGER, GL11C.GL_UNSIGNED_INT, out);
        GL11C.glBindTexture(target, previous);
        return out;
    }

    /** Bytes the images take (scene profile). */
    long bytes() {
        long total = 0;
        for (int i = 0; i < ids.length; i++) {
            if (ids[i] == 0) {
                continue;
            }
            PackImages.Image image = declared.all().get(i);
            long texels = (long) image.width(screenWidth) * Math.max(1, image.height(screenHeight)) * Math.max(1, image.depth());
            total += texels * bytesPerTexel(formats[i].name());
        }
        return total;
    }

    private static int bytesPerTexel(String format) {
        int channels = format.startsWith("RGBA") ? 4 : format.startsWith("RGB") ? 3 : format.startsWith("RG") ? 2 : 1;
        int bits = format.contains("32") ? 32 : format.contains("16") ? 16 : 8;
        return channels * bits / 8;
    }

    @Override
    public void close() {
        for (int i = 0; i < ids.length; i++) {
            if (ids[i] != 0) {
                com.mojang.blaze3d.platform.GlStateManager._deleteTexture(ids[i]);
                ids[i] = 0;
            }
        }
    }
}
