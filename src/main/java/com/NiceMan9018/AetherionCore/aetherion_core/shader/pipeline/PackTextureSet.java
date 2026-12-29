package com.NiceMan9018.AetherionCore.aetherion_core.shader.pipeline;

import com.NiceMan9018.AetherionCore.aetherion_core.shader.pack.PackTextures;
import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.platform.TextureUtil;
import com.mojang.logging.LogUtils;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import javax.annotation.Nullable;
import net.minecraft.client.Minecraft;
import net.minecraft.resources.ResourceLocation;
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
            ids.add(texture.png() != null ? upload(texture, packName, decoded.get(texture)) : 0);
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

    /** Index of the texture a program of {@code stage} samples under {@code sampler}, or -1. */
    int find(String stage, String sampler, java.util.Set<Integer> written) {
        PackTextures.Texture texture = textures.lookup(stage, sampler, written);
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
