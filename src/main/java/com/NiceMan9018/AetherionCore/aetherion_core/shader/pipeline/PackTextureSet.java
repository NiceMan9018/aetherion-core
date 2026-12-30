package com.NiceMan9018.AetherionCore.aetherion_core.shader.pipeline;

import com.NiceMan9018.AetherionCore.aetherion_core.shader.pack.PackTextures;
import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.platform.TextureUtil;
import com.mojang.logging.LogUtils;
import com.NiceMan9018.AetherionCore.aetherion_core.shader.target.PixelUnpack;
import com.NiceMan9018.AetherionCore.aetherion_core.shader.target.TargetFormat;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import javax.annotation.Nullable;
import net.minecraft.client.Minecraft;
import net.minecraft.resources.ResourceLocation;
import org.lwjgl.opengl.GL11C;
import org.lwjgl.opengl.GL12C;
import org.lwjgl.opengl.GL30C;
import org.lwjgl.system.MemoryUtil;
import org.slf4j.Logger;

/**
 * The GL side of a pack's {@link PackTextures}: its images uploaded once when the pipeline is built,
 * and game textures ({@code minecraft:textures/atlas/blocks.png}) looked up when bound. Programs
 * find a texture by stage and sampler name ({@link #find}) and bind it by index. Render thread only.
 */
final class PackTextureSet implements AutoCloseable {
    private static final Logger LOGGER = LogUtils.getLogger();

    private final PackTextures textures;
    private final List<PackTextures.Texture> entries = new ArrayList<>();
    /** GL texture per entry; 0 for a game texture (resolved when bound) or an image that failed. */
    private final List<Integer> ids = new ArrayList<>();
    private final Map<PackTextures.Texture, Integer> indices = new IdentityHashMap<>();
    /** Images uploaded (self-test). */
    int uploaded;
    /** Samplers of compiled programs that read one of these textures (self-test). */
    int boundSamplers;

    /** The pack's custom images ({@code image.<name>}); {@link PackImageSet#NONE} when it declares none or GL can't hold them. */
    final PackImageSet images;

    PackTextureSet(PackTextures textures, String packName) {
        this(textures, PackImageSet.NONE, packName);
    }

    PackTextureSet(PackTextures textures, PackImageSet images, String packName) {
        this(textures, images, packName, Map.of());
    }

    /** The images of {@link #PackTextureSet(PackTextures, PackImageSet, String, Map)}, any thread; what fails is left out. */
    static Map<PackTextures.Texture, NativeImage> decode(PackTextures textures) {
        Map<PackTextures.Texture, NativeImage> out = new IdentityHashMap<>();
        for (PackTextures.Texture texture : all(textures)) {
            if (texture.png() != null && !out.containsKey(texture)) {
                try {
                    out.put(texture, NativeImage.read(new ByteArrayInputStream(texture.png())));
                } catch (IOException | RuntimeException e) {
                    // Reported when it is uploaded.
                }
            }
        }
        return out;
    }

    private static List<PackTextures.Texture> all(PackTextures textures) {
        List<PackTextures.Texture> all = new ArrayList<>();
        if (textures.noise() != null) {
            all.add(textures.noise());
        }
        textures.byStage().values().forEach(stage -> all.addAll(stage.values()));
        all.addAll(textures.custom().values());
        return all;
    }

    /** @param decoded images read already; they are closed here */
    PackTextureSet(PackTextures textures, PackImageSet images, String packName, Map<PackTextures.Texture, NativeImage> decoded) {
        this.textures = textures;
        this.images = images;
        for (PackTextures.Texture texture : all(textures)) {
            if (indices.containsKey(texture)) {
                continue;
            }
            indices.put(texture, entries.size());
            entries.add(texture);
            ids.add(texture.png() != null ? upload(texture, packName, decoded.get(texture))
                    : texture.raw() != null ? uploadRaw(texture, packName) : 0);
        }
    }

    private int upload(PackTextures.Texture texture, String packName, @Nullable NativeImage decoded) {
        try (NativeImage image = decoded != null ? decoded : NativeImage.read(new ByteArrayInputStream(texture.png()))) {
            int id = TextureUtil.generateTextureId();
            TextureUtil.prepareImage(id, image.getWidth(), image.getHeight());
            image.upload(0, 0, 0, 0, 0, image.getWidth(), image.getHeight(), texture.blur(), texture.clamp(), false, false);
            uploaded++;
            return id;
        } catch (IOException | RuntimeException e) {
            LOGGER.warn("[{}] texture {} could not be loaded: {}", packName, texture.path(), e.getMessage());
            return 0;
        }
    }

    private int uploadRaw(PackTextures.Texture texture, String packName) {
        PackTextures.Raw raw = texture.raw();
        TargetFormat format = TargetFormat.byName(raw.internalFormat());
        if (format == null) {
            LOGGER.warn("[{}] texture {}: format {} has no GL format; left out", packName, texture.path(), raw.internalFormat());
            return 0;
        }
        int target = target(raw);
        int id = TextureUtil.generateTextureId();
        int previous = GL11C.glGetInteger(PackImageSet.binding(target));
        GL11C.glBindTexture(target, id);
        int filter = texture.blur() && !format.integer() ? GL11C.GL_LINEAR : GL11C.GL_NEAREST;
        int wrap = texture.clamp() ? GL12C.GL_CLAMP_TO_EDGE : GL11C.GL_REPEAT;
        GL11C.glTexParameteri(target, GL11C.GL_TEXTURE_MIN_FILTER, filter);
        GL11C.glTexParameteri(target, GL11C.GL_TEXTURE_MAG_FILTER, filter);
        GL11C.glTexParameteri(target, GL11C.GL_TEXTURE_WRAP_S, wrap);
        GL11C.glTexParameteri(target, GL11C.GL_TEXTURE_WRAP_T, wrap);
        GL11C.glTexParameteri(target, GL12C.GL_TEXTURE_WRAP_R, wrap);
        GL11C.glTexParameteri(target, GL12C.GL_TEXTURE_MAX_LEVEL, 0);
        ByteBuffer data = MemoryUtil.memAlloc(raw.data().length).put(raw.data()).flip();
        int pixels = pixelFormat(raw.format());
        int type = pixelType(raw.type());
        try (PixelUnpack ignored = PixelUnpack.tight()) {
            switch (raw.dimensions()) {
                case 1 -> GL11C.glTexImage1D(target, 0, format.internalFormat(), raw.width(), 0, pixels, type, data);
                case 3 -> GL12C.glTexImage3D(target, 0, format.internalFormat(), raw.width(), raw.height(), raw.depth(), 0,
                        pixels, type, data);
                default -> GL11C.glTexImage2D(target, 0, format.internalFormat(), raw.width(), raw.height(), 0, pixels, type, data);
            }
        } finally {
            MemoryUtil.memFree(data);
            GL11C.glBindTexture(target, previous);
        }
        uploaded++;
        return id;
    }

    private static int target(PackTextures.Raw raw) {
        return raw.dimensions() == 3 ? GL12C.GL_TEXTURE_3D : raw.dimensions() == 1 ? GL11C.GL_TEXTURE_1D : GL11C.GL_TEXTURE_2D;
    }

    private static int pixelFormat(String name) {
        return switch (name) {
            case "red" -> GL11C.GL_RED;
            case "rg" -> GL30C.GL_RG;
            case "rgb" -> GL11C.GL_RGB;
            case "bgr" -> GL12C.GL_BGR;
            case "bgra" -> GL12C.GL_BGRA;
            case "red_integer" -> GL30C.GL_RED_INTEGER;
            case "rg_integer" -> GL30C.GL_RG_INTEGER;
            case "rgb_integer" -> GL30C.GL_RGB_INTEGER;
            case "rgba_integer" -> GL30C.GL_RGBA_INTEGER;
            default -> GL11C.GL_RGBA;
        };
    }

    private static int pixelType(String name) {
        return switch (name) {
            case "byte" -> GL11C.GL_BYTE;
            case "short" -> GL11C.GL_SHORT;
            case "unsigned_short" -> GL11C.GL_UNSIGNED_SHORT;
            case "half_float" -> GL30C.GL_HALF_FLOAT;
            case "int" -> GL11C.GL_INT;
            case "unsigned_int" -> GL11C.GL_UNSIGNED_INT;
            case "float" -> GL11C.GL_FLOAT;
            default -> GL11C.GL_UNSIGNED_BYTE;
        };
    }

    /** GL_TEXTURE_1D, _2D or _3D of an index from {@link #find}. */
    int target(int index) {
        PackTextures.Raw raw = entries.get(index).raw();
        return raw != null ? target(raw) : GL11C.GL_TEXTURE_2D;
    }

    /** Index of the texture a program of {@code stage} samples under {@code sampler}, or -1. */
    int find(String stage, String sampler, java.util.Set<Integer> written, int dimensions) {
        PackTextures.Texture texture = textures.lookup(stage, sampler, written, dimensions);
        Integer index = texture != null ? indices.get(texture) : null;
        return index != null ? index : -1;
    }

    /** Textures the pack declared (images and game textures). */
    int declared() {
        return entries.size();
    }

    /** The GL texture of an index from {@link #find} (0 if it could not be loaded). */
    int texture(int index) {
        int id = ids.get(index);
        if (id != 0) {
            return id;
        }
        String resource = entries.get(index).resource();
        return resource != null ? gameTexture(resource) : 0;
    }

    private static int gameTexture(String resource) {
        ResourceLocation location = ResourceLocation.tryParse(resource);
        return location == null ? 0 : Minecraft.getInstance().getTextureManager().getTexture(location).getId();
    }

    @Nullable
    PackTextures.Texture entry(int index) {
        return index >= 0 && index < entries.size() ? entries.get(index) : null;
    }

    @Override
    public void close() {
        images.close();
        for (int id : ids) {
            if (id != 0) {
                TextureUtil.releaseTextureId(id);
            }
        }
        ids.replaceAll(id -> 0);
    }
}
