package com.NiceMan9018.AetherionCore.aetherion_core.shader.pack;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import javax.annotation.Nullable;

/**
 * The pack's own images ({@code IRIS_FEATURE_CUSTOM_IMAGES}), declared in {@code shaders.properties}:
 * <pre>
 * image.&lt;name&gt; = &lt;sampler|none&gt; &lt;pixel format&gt; &lt;internal format&gt; &lt;pixel type&gt; &lt;clear&gt; &lt;relative&gt; &lt;sizes&gt;
 * </pre>
 * {@code <name>} is the image uniform ({@code imageLoad}/{@code imageStore}), the sampler name reads
 * the same texture through a sampler ({@code none}: no sampler). Sizes: one, two or three numbers
 * (a 1D, 2D or 3D image), or with {@code relative = true} two factors of the screen size (2D).
 * {@code clear = true} empties the image at the start of every frame. A size may be written as a
 * macro (Complementary: {@code COLORED_LIGHTING 64 COLORED_LIGHTING}); it is replaced by its value.
 * At most 16 images, as in Iris.
 */
public final class PackImages {
    public static final int MAX_IMAGES = 16;
    public static final PackImages NONE = new PackImages(List.of());

    /** Pixel formats (the data's layout when the image is cleared or uploaded). */
    public static final Set<String> PIXEL_FORMATS = Set.of("RED", "RG", "RGB", "BGR", "RGBA", "BGRA",
            "RED_INTEGER", "RG_INTEGER", "RGB_INTEGER", "BGR_INTEGER", "RGBA_INTEGER", "BGRA_INTEGER");
    public static final Set<String> PIXEL_TYPES = Set.of("BYTE", "SHORT", "INT", "HALF_FLOAT", "FLOAT",
            "UNSIGNED_BYTE", "UNSIGNED_BYTE_3_3_2", "UNSIGNED_BYTE_2_3_3_REV", "UNSIGNED_SHORT",
            "UNSIGNED_SHORT_5_6_5", "UNSIGNED_SHORT_5_6_5_REV", "UNSIGNED_SHORT_4_4_4_4", "UNSIGNED_SHORT_4_4_4_4_REV",
            "UNSIGNED_SHORT_5_5_5_1", "UNSIGNED_SHORT_1_5_5_5_REV", "UNSIGNED_INT", "UNSIGNED_INT_8_8_8_8",
            "UNSIGNED_INT_8_8_8_8_REV", "UNSIGNED_INT_10_10_10_2", "UNSIGNED_INT_2_10_10_10_REV");

    /**
     * One declared image. Names of formats and types are upper case, as in the GL enums without
     * {@code GL_}.
     *
     * @param sampler   sampler name, or null for {@code none}
     * @param dimensions 1, 2 or 3
     * @param width     pixels (0 when relative)
     * @param height    pixels (0 for 1D or relative)
     * @param depth     pixels (0 unless 3D)
     */
    public record Image(String name, @Nullable String sampler, String pixelFormat, String internalFormat,
                        String pixelType, boolean clear, int dimensions, int width, int height, int depth,
                        boolean relative, float relativeWidth, float relativeHeight) {
        /** Integer formats ({@code R32UI}, {@code RG16I}): read with {@code usampler}/{@code isampler}, no filtering. */
        public boolean integer() {
            return internalFormat.endsWith("I"); // ...UI and ...I; no other format ends in I
        }

        /** Width and height for a screen of the given size (relative images follow the screen). */
        public int width(int screenWidth) {
            return relative ? Math.max(1, (int) (screenWidth * relativeWidth)) : width;
        }

        public int height(int screenHeight) {
            return relative ? Math.max(1, (int) (screenHeight * relativeHeight)) : height;
        }
    }

    private final List<Image> images;

    private PackImages(List<Image> images) {
        this.images = Collections.unmodifiableList(images);
    }

    /** In declaration order. */
    public List<Image> all() {
        return images;
    }

    public boolean isEmpty() {
        return images.isEmpty();
    }

    @Nullable
    public Image byName(String name) {
        for (Image image : images) {
            if (image.name.equals(name)) {
                return image;
            }
        }
        return null;
    }

    /** Index of the image whose image uniform is {@code name}, or -1. */
    public int indexOfImage(String name) {
        for (int i = 0; i < images.size(); i++) {
            if (images.get(i).name.equals(name)) {
                return i;
            }
        }
        return -1;
    }

    /** Index of the image whose sampler is {@code name}, or -1. */
    public int indexOfSampler(String name) {
        for (int i = 0; i < images.size(); i++) {
            if (name.equals(images.get(i).sampler)) {
                return i;
            }
        }
        return -1;
    }

    /**
     * @param macros the macros {@code shaders.properties} was read with, for sizes written as a macro
     */
    public static PackImages parse(PackProperties properties, Map<String, String> macros, Consumer<String> warnings) {
        List<Image> images = new ArrayList<>();
        for (String name : properties.order("image.")) {
            String key = "image." + name;
            String value = properties.get(key);
            if (value == null) {
                continue;
            }
            if (images.size() == MAX_IMAGES) {
                warnings.accept(key + ": only " + MAX_IMAGES + " images are allowed; ignored");
                continue;
            }
            Image image = parseOne(name, value, macros, warnings);
            if (image != null) {
                images.add(image);
            }
        }
        return images.isEmpty() ? NONE : new PackImages(images);
    }

    @Nullable
    private static Image parseOne(String name, String value, Map<String, String> macros, Consumer<String> warnings) {
        String key = "image." + name;
        String[] parts = value.strip().split("\\s+");
        if (parts.length < 7) {
            warnings.accept(key + " = '" + value + "': expected sampler, formats, type, clear, relative and a size; ignored");
            return null;
        }
        String sampler = parts[0].equals("none") ? null : parts[0];
        String pixelFormat = parts[1].toUpperCase(Locale.ROOT);
        String internalFormat = parts[2].toUpperCase(Locale.ROOT);
        String pixelType = parts[3].toUpperCase(Locale.ROOT);
        if (!PIXEL_FORMATS.contains(pixelFormat) || !ProgramDirectives.TARGET_FORMATS.contains(internalFormat)
                || !PIXEL_TYPES.contains(pixelType)) {
            warnings.accept(key + ": unknown format '" + parts[1] + " " + parts[2] + " " + parts[3] + "'; ignored");
            return null;
        }
        boolean clear = Boolean.parseBoolean(parts[4]);
        boolean relative = Boolean.parseBoolean(parts[5]);
        try {
            if (relative) {
                if (parts.length != 8) {
                    warnings.accept(key + ": a relative image takes two size factors; ignored");
                    return null;
                }
                float w = Float.parseFloat(expand(parts[6], macros));
                float h = Float.parseFloat(expand(parts[7], macros));
                if (!(w > 0) || !(h > 0)) {
                    warnings.accept(key + ": size factors must be above 0; ignored");
                    return null;
                }
                return new Image(name, sampler, pixelFormat, internalFormat, pixelType, clear, 2, 0, 0, 0, true, w, h);
            }
            int count = parts.length - 6;
            if (count > 3) {
                warnings.accept(key + ": at most three sizes (a 3D image); ignored");
                return null;
            }
            int[] size = new int[3];
            for (int i = 0; i < count; i++) {
                size[i] = (int) Float.parseFloat(expand(parts[6 + i], macros));
                if (size[i] <= 0) {
                    warnings.accept(key + ": sizes must be above 0; ignored");
                    return null;
                }
            }
            return new Image(name, sampler, pixelFormat, internalFormat, pixelType, clear, count, size[0], size[1], size[2],
                    false, 0, 0);
        } catch (NumberFormatException e) {
            warnings.accept(key + " = '" + value + "': a size is not a number; ignored");
            return null;
        }
    }

    /** A size token: itself, or the value of the macro it names (followed through a few levels). */
    static String expand(String token, Map<String, String> macros) {
        String current = token;
        for (int depth = 0; depth < 8; depth++) {
            String value = macros.get(current);
            if (value == null || value.isEmpty()) {
                return current;
            }
            current = value.strip();
        }
        return current;
    }
}
