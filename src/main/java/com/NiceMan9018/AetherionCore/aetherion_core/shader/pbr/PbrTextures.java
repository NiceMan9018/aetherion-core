package com.NiceMan9018.AetherionCore.aetherion_core.shader.pbr;

import com.NiceMan9018.AetherionCore.aetherion_core.Aetherion_core;
import com.NiceMan9018.AetherionCore.aetherion_core.mixin.accessor.TextureAtlasAccessor;
import com.NiceMan9018.AetherionCore.aetherion_core.mixin.accessor.TextureManagerAccessor;
import com.NiceMan9018.AetherionCore.aetherion_core.shader.ShaderPackManager;
import com.NiceMan9018.AetherionCore.aetherion_core.shader.target.PixelUnpack;
import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.platform.TextureUtil;
import com.mojang.logging.LogUtils;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Properties;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.AbstractTexture;
import com.NiceMan9018.AetherionCore.aetherion_core.material.AnimatedSprites;
import net.minecraft.client.renderer.texture.SpriteContents;
import net.minecraft.client.renderer.texture.SpriteTicker;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.resources.metadata.animation.AnimationMetadataSection;
import net.minecraft.client.resources.metadata.animation.FrameSize;
import net.minecraft.client.resources.metadata.texture.TextureMetadataSection;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.metadata.MetadataSectionSerializer;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.server.packs.resources.ResourceManagerReloadListener;
import net.minecraft.server.packs.resources.ResourceMetadata;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RegisterClientReloadListenersEvent;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.opengl.GL11C;
import org.lwjgl.system.MemoryUtil;
import org.slf4j.Logger;

/**
 * IP.6: a resource pack's normal and specular maps for the pack samplers {@code normals} and
 * {@code specular}. Each texture a draw uses has up to two companions, found by its GL id and loaded
 * the first time a shader pack samples one:
 * <ul>
 * <li>an atlas gets textures of its own size and layout, so the draw's texture coordinates fit both;
 * sprites without a map keep the default colour, animated maps run in step with the atlas;</li>
 * <li>any other texture (entities, armour) gets {@code <path>_n.png} and {@code <path>_s.png}.</li>
 * </ul>
 * Render thread only.
 */
@EventBusSubscriber(modid = Aetherion_core.MODID, value = Dist.CLIENT)
public final class PbrTextures {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final ResourceLocation FORMAT_FILE = ResourceLocation.withDefaultNamespace("optifine/texture.properties");
    /** ABGR. A flat normal, with the values OptiFine and Iris use, and no reflection at all. */
    public static final int DEFAULT_NORMAL = 0xFFFF7F7F;
    public static final int DEFAULT_SPECULAR = 0;
    private static final int FILL_ROWS = 64;

    /** Companion texture ids of one texture; 0 = none, use the default. */
    public record Maps(int normal, int specular) {
        static final Maps NONE = new Maps(0, 0);
    }

    private record Animated(SpriteContents contents, SpriteTicker ticker, int x, int y) {
    }

    /** The animated sprites of one companion atlas. */
    private record AnimatedAtlas(int texture, boolean discrete, boolean mipmapped, List<Animated> sprites) {
    }

    private record Image(NativeImage pixels, ResourceMetadata metadata) {
    }

    private static final Int2ObjectOpenHashMap<Maps> LOADED = new Int2ObjectOpenHashMap<>();
    /** By the id of the atlas they belong to. */
    private static final Int2ObjectOpenHashMap<List<AnimatedAtlas>> ANIMATED = new Int2ObjectOpenHashMap<>();
    /** Animation ticks of each atlas since it was stitched: a companion made later starts at the same point. */
    private static final Map<TextureAtlas, Integer> ATLAS_TICKS = new IdentityHashMap<>();
    @Nullable
    private static PbrFormat format;

    /** Self-test only: files by location, looked at before the resource packs. */
    @Nullable
    public static Map<ResourceLocation, byte[]> filesForTest;

    private PbrTextures() {
    }

    @SubscribeEvent
    static void onRegisterReloadListeners(RegisterClientReloadListenersEvent event) {
        event.registerReloadListener((ResourceManagerReloadListener) PbrTextures::onReload);
    }

    private static void onReload(ResourceManager resources) {
        clear();
        PbrFormat before = format;
        format = readFormat(resources);
        if (!Objects.equals(before, format)) {
            LOGGER.info("Resource pack material format: {}", format == null ? "none declared" : format.macros());
            ShaderPackManager.reloadForMacros();
        }
    }

    @Nullable
    private static PbrFormat readFormat(ResourceManager resources) {
        Optional<Resource> file = resources.getResource(FORMAT_FILE);
        if (file.isEmpty()) {
            return null;
        }
        try (InputStream in = file.get().open()) {
            Properties properties = new Properties();
            properties.load(in);
            return PbrFormat.parse(properties.getProperty("format"));
        } catch (IOException | IllegalArgumentException e) {
            LOGGER.warn("Could not read {}", FORMAT_FILE, e);
            return null;
        }
    }

    /** The format the resource packs declare, or null. */
    @Nullable
    public static PbrFormat format() {
        return format;
    }

    /** The maps of texture {@code id}, loaded on first use. Keeps the bound texture. */
    public static Maps of(int id) {
        Maps maps = LOADED.get(id);
        if (maps == null) {
            int bound = GL11C.glGetInteger(GL11C.GL_TEXTURE_BINDING_2D);
            try {
                maps = load(id);
            } catch (RuntimeException e) {
                LOGGER.error("Could not load the normal and specular maps of texture {}", id, e);
                maps = Maps.NONE;
            } finally {
                GlStateManager._bindTexture(bound);
            }
            LOADED.put(id, maps);
        }
        return maps;
    }

    private static Maps load(int id) {
        if (id <= 0) {
            return Maps.NONE;
        }
        Minecraft minecraft = Minecraft.getInstance();
        ResourceManager resources = minecraft.getResourceManager();
        for (Map.Entry<ResourceLocation, AbstractTexture> entry
                : ((TextureManagerAccessor) minecraft.getTextureManager()).aetherion$byPath().entrySet()) {
            if (entry.getValue().getId() != id) {
                continue;
            }
            if (entry.getValue() instanceof TextureAtlas atlas) {
                long start = System.nanoTime();
                int normal = loadAtlas(resources, atlas, PbrPaths.NORMAL, DEFAULT_NORMAL);
                int specular = loadAtlas(resources, atlas, PbrPaths.SPECULAR, DEFAULT_SPECULAR);
                if (normal != 0 || specular != 0) {
                    LOGGER.info("{}: normal and specular maps loaded in {} ms", atlas.location(),
                            (System.nanoTime() - start) / 1_000_000);
                }
                return new Maps(normal, specular);
            }
            return new Maps(loadSingle(resources, entry.getKey(), PbrPaths.NORMAL),
                    loadSingle(resources, entry.getKey(), PbrPaths.SPECULAR));
        }
        return Maps.NONE; // not a registered texture: no file to look beside
    }

    private static int loadSingle(ResourceManager resources, ResourceLocation path, String suffix) {
        String companion = PbrPaths.companion(path.getPath(), suffix);
        Image image = companion == null ? null : read(resources, path.withPath(companion));
        if (image == null) {
            return 0;
        }
        TextureMetadataSection section = section(image.metadata, TextureMetadataSection.SERIALIZER, null);
        int id = TextureUtil.generateTextureId();
        int width = image.pixels.getWidth();
        int height = image.pixels.getHeight();
        TextureUtil.prepareImage(id, 0, width, height);
        image.pixels.upload(0, 0, 0, 0, 0, width, height, section != null && section.isBlur(),
                section != null && section.isClamp(), false, true);
        if (discrete(suffix)) {
            setFilter(true, false);
        }
        return id;
    }

    private static int loadAtlas(ResourceManager resources, TextureAtlas atlas, String suffix, int defaultColour) {
        TextureAtlasAccessor size = (TextureAtlasAccessor) atlas;
        int mipLevel = size.aetherion$mipLevel();
        boolean discrete = discrete(suffix);
        int id = 0;
        int count = 0;
        List<Animated> animated = new ArrayList<>();
        for (TextureAtlasSprite sprite : atlas.getTextures().values()) {
            ResourceLocation name = sprite.contents().name();
            Image image = read(resources, name.withPath("textures/" + name.getPath() + suffix + ".png"));
            if (image == null) {
                continue;
            }
            if (id == 0) {
                id = TextureUtil.generateTextureId();
                TextureUtil.prepareImage(id, mipLevel, size.aetherion$width(), size.aetherion$height());
                fill(mipLevel, size.aetherion$width(), size.aetherion$height(), defaultColour);
            }
            if (uploadSprite(atlas, sprite, image, mipLevel, discrete, animated)) {
                count++;
            }
        }
        if (id == 0) {
            return 0;
        }
        setFilter(discrete, mipLevel > 0);
        if (!animated.isEmpty()) {
            ANIMATED.computeIfAbsent(atlas.getId(), key -> new ArrayList<>())
                    .add(new AnimatedAtlas(id, discrete, mipLevel > 0, animated));
        }
        LOGGER.info("{}: {} of {} sprites have a {} map ({} animated)", atlas.location(), count, atlas.getTextures().size(),
                suffix.equals(PbrPaths.NORMAL) ? "normal" : "specular", animated.size());
        return id;
    }

    /** Uploads one map at its sprite's place; false when the file does not fit. */
    private static boolean uploadSprite(TextureAtlas atlas, TextureAtlasSprite sprite, Image image, int mipLevel,
                                        boolean discrete, List<Animated> animated) {
        ResourceLocation name = sprite.contents().name();
        int width = sprite.contents().width();
        int height = sprite.contents().height();
        AnimationMetadataSection animation = section(image.metadata, AnimationMetadataSection.SERIALIZER, AnimationMetadataSection.EMPTY);
        NativeImage pixels = image.pixels;
        FrameSize frame = animation.calculateFrameSize(pixels.getWidth(), pixels.getHeight());
        if (pixels.getWidth() % frame.width() != 0 || pixels.getHeight() % frame.height() != 0) {
            LOGGER.warn("A map of {} is {}x{}, not a multiple of its frame size {}x{}", name, pixels.getWidth(),
                    pixels.getHeight(), frame.width(), frame.height());
            pixels.close();
            return false;
        }
        int columns = pixels.getWidth() / frame.width();
        int rows = pixels.getHeight() / frame.height();
        if (frame.width() != width || frame.height() != height) {
            pixels = resize(pixels, columns * width, rows * height);
        }
        SpriteContents contents = new SpriteContents(name, new FrameSize(width, height), pixels, image.metadata);
        contents.byMipLevel = mipmaps(pixels, mipLevel, discrete);
        ((AnimatedSprites) contents).aetherion$pin(); // sampled by packs through the block atlas's coordinates
        contents.uploadFirstFrame(sprite.getX(), sprite.getY());
        SpriteTicker ticker = contents.createTicker();
        if (ticker == null) {
            contents.close();
            return true;
        }
        int cycle = cycleTicks(animation, columns * rows);
        for (int i = cycle > 0 ? ATLAS_TICKS.getOrDefault(atlas, 0) % cycle : 0; i > 0; i--) {
            ticker.tickAndUpload(sprite.getX(), sprite.getY());
        }
        animated.add(new Animated(contents, ticker, sprite.getX(), sprite.getY()));
        return true;
    }

    /** Ticks until an animation repeats, counting the frames vanilla keeps. */
    private static int cycleTicks(AnimationMetadataSection animation, int frameCount) {
        int[] listed = new int[1];
        int[] ticks = new int[1];
        animation.forEachFrame((index, time) -> {
            listed[0]++;
            ticks[0] += time > 0 && index >= 0 && index < frameCount ? time : 0;
        });
        return listed[0] == 0 ? frameCount * animation.getDefaultFrameTime() : ticks[0];
    }

    private static NativeImage[] mipmaps(NativeImage image, int mipLevel, boolean labPbrSpecular) {
        NativeImage[] levels = new NativeImage[mipLevel + 1];
        levels[0] = image;
        for (int level = 1; level <= mipLevel; level++) {
            NativeImage from = levels[level - 1];
            int width = Math.max(1, from.getWidth() >> 1);
            int height = Math.max(1, from.getHeight() >> 1);
            NativeImage to = new NativeImage(width, height, false);
            for (int y = 0; y < height; y++) {
                int y1 = Math.min(y * 2 + 1, from.getHeight() - 1);
                for (int x = 0; x < width; x++) {
                    int x1 = Math.min(x * 2 + 1, from.getWidth() - 1);
                    int a = from.getPixelRGBA(x * 2, y * 2);
                    int b = from.getPixelRGBA(x1, y * 2);
                    int c = from.getPixelRGBA(x * 2, y1);
                    int d = from.getPixelRGBA(x1, y1);
                    to.setPixelRGBA(x, y, labPbrSpecular ? PbrMipmaps.labPbrSpecular(a, b, c, d) : PbrMipmaps.average(a, b, c, d));
                }
            }
            levels[level] = to;
        }
        return levels;
    }

    /** Scales to exactly this size (the nearest pixel up by whole steps, else blended); closes the original. */
    private static NativeImage resize(NativeImage image, int width, int height) {
        NativeImage out = new NativeImage(width, height, false);
        if (width % image.getWidth() == 0 && height % image.getHeight() == 0) {
            int stepX = width / image.getWidth();
            int stepY = height / image.getHeight();
            for (int y = 0; y < height; y++) {
                for (int x = 0; x < width; x++) {
                    out.setPixelRGBA(x, y, image.getPixelRGBA(x / stepX, y / stepY));
                }
            }
        } else {
            image.resizeSubRectTo(0, 0, image.getWidth(), image.getHeight(), out);
        }
        image.close();
        return out;
    }

    /** Fills every level of the bound texture with one colour, some rows at a time. */
    private static void fill(int mipLevel, int width, int height, int colour) {
        ByteBuffer rows = MemoryUtil.memAlloc(width * FILL_ROWS * 4);
        try (PixelUnpack ignored = PixelUnpack.tight()) {
            for (int i = 0; i < width * FILL_ROWS; i++) {
                rows.putInt(i * 4, colour);
            }
            for (int level = 0; level <= mipLevel; level++) {
                int levelWidth = Math.max(1, width >> level);
                int levelHeight = Math.max(1, height >> level);
                for (int y = 0; y < levelHeight; y += FILL_ROWS) {
                    GL11C.glTexSubImage2D(GL11C.GL_TEXTURE_2D, level, 0, y, levelWidth, Math.min(FILL_ROWS, levelHeight - y),
                            GL11C.GL_RGBA, GL11C.GL_UNSIGNED_BYTE, rows);
                }
            }
        } finally {
            MemoryUtil.memFree(rows);
        }
    }

    /** labPBR's specular values must not be blended with their neighbours. */
    private static boolean discrete(String suffix) {
        return format != null && suffix.equals(PbrPaths.SPECULAR);
    }

    private static void setFilter(boolean discrete, boolean mipmapped) {
        GlStateManager._texParameter(GL11C.GL_TEXTURE_2D, GL11C.GL_TEXTURE_MIN_FILTER, !mipmapped ? GL11C.GL_NEAREST
                : discrete ? GL11C.GL_NEAREST_MIPMAP_NEAREST : GL11C.GL_NEAREST_MIPMAP_LINEAR);
        GlStateManager._texParameter(GL11C.GL_TEXTURE_2D, GL11C.GL_TEXTURE_MAG_FILTER, GL11C.GL_NEAREST);
    }

    @Nullable
    private static Image read(ResourceManager resources, ResourceLocation file) {
        try {
            byte[] test = filesForTest == null ? null : filesForTest.get(file);
            if (test != null) {
                byte[] metadata = filesForTest.get(file.withSuffix(".mcmeta"));
                return new Image(NativeImage.read(new ByteArrayInputStream(test)), metadata == null ? ResourceMetadata.EMPTY
                        : ResourceMetadata.fromJsonStream(new ByteArrayInputStream(metadata)));
            }
            Optional<Resource> resource = resources.getResource(file);
            if (resource.isEmpty()) {
                return null;
            }
            ResourceMetadata metadata = resource.get().metadata();
            try (InputStream in = resource.get().open()) {
                return new Image(NativeImage.read(in), metadata);
            }
        } catch (IOException | RuntimeException e) {
            LOGGER.warn("Could not read {}", file, e);
            return null;
        }
    }

    private static <T> T section(ResourceMetadata metadata, MetadataSectionSerializer<T> type, @Nullable T otherwise) {
        try {
            return metadata.getSection(type).orElse(otherwise);
        } catch (RuntimeException e) {
            LOGGER.warn("Unreadable texture metadata", e);
            return otherwise;
        }
    }

    /** An atlas was stitched again: its layout and the resource packs may have changed. */
    public static void onAtlasStitched(TextureAtlas atlas) {
        ATLAS_TICKS.put(atlas, 0);
        clear();
    }

    /** After an atlas moved its animations on by one tick. */
    public static void onAtlasTicked(TextureAtlas atlas) {
        ATLAS_TICKS.merge(atlas, 1, Integer::sum);
        List<AnimatedAtlas> companions = ANIMATED.get(atlas.getId());
        if (companions == null) {
            return;
        }
        for (AnimatedAtlas companion : companions) {
            GlStateManager._bindTexture(companion.texture);
            for (Animated sprite : companion.sprites) {
                sprite.ticker.tickAndUpload(sprite.x, sprite.y);
            }
            setFilter(companion.discrete, companion.mipmapped); // an upload sets vanilla's
        }
        atlas.bind();
    }

    /** Texture {@code id} is being deleted: its id may be used again for another one. */
    public static void onTextureDeleted(int id) {
        if (!LOADED.isEmpty()) {
            free(id, LOADED.remove(id));
        }
    }

    /** Frees every map; they load again when next sampled. */
    public static void clear() {
        if (LOADED.isEmpty()) {
            return;
        }
        Int2ObjectOpenHashMap<Maps> maps = LOADED.clone();
        LOADED.clear();
        maps.int2ObjectEntrySet().forEach(entry -> free(entry.getIntKey(), entry.getValue()));
    }

    private static void free(int id, @Nullable Maps maps) {
        if (maps == null) {
            return;
        }
        List<AnimatedAtlas> animated = ANIMATED.remove(id);
        if (animated != null) {
            for (AnimatedAtlas atlas : animated) {
                for (Animated sprite : atlas.sprites) {
                    sprite.ticker.close();
                    sprite.contents.close();
                }
            }
        }
        if (maps.normal != 0) {
            TextureUtil.releaseTextureId(maps.normal);
        }
        if (maps.specular != 0) {
            TextureUtil.releaseTextureId(maps.specular);
        }
    }

    /** Self-test: animation ticks of {@code atlas} since it was stitched. */
    public static int ticksForTest(TextureAtlas atlas) {
        return ATLAS_TICKS.getOrDefault(atlas, 0);
    }
}
