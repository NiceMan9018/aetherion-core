package com.NiceMan9018.AetherionCore.aetherion_core.shader.pack;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import javax.annotation.Nullable;

/**
 * The pack's shader storage buffers ({@code IRIS_FEATURE_SSBO}), declared in {@code shaders.properties}:
 * <pre>
 * bufferObject.&lt;index&gt; = &lt;bytes&gt;
 * bufferObject.&lt;index&gt; = &lt;bytes&gt; &lt;file&gt;
 * bufferObject.&lt;index&gt; = &lt;bytes per pixel&gt; &lt;relative&gt; &lt;scale x&gt; &lt;scale y&gt;
 * </pre>
 * The index (0 to {@value #MAX_INDEX}) is the binding the pack's GLSL names
 * ({@code layout(std430, binding = N) buffer ...}). A buffer starts as zeros, or with the bytes of the
 * file (relative to the shaders folder; at most the buffer's size) and the rest zeros, and keeps its
 * contents from frame to frame: packs clear what they need themselves. A relative buffer holds
 * {@code bytes × floor(width × scale x) × floor(height × scale y)} for the screen's size and is made
 * again (as zeros) when the screen changes. A size may be written as a macro, as image sizes can.
 */
public final class PackBuffers {
    /** Highest binding a pack may use (as in Iris: the ones above are kept for the loader). */
    public static final int MAX_INDEX = 8;
    public static final PackBuffers NONE = new PackBuffers(List.of());

    /**
     * One declared buffer.
     *
     * @param bytes   its size, or with {@code relative} the bytes per pixel
     * @param content the starting bytes from its file, or null (zeros)
     */
    public record Buffer(int index, long bytes, boolean relative, float scaleX, float scaleY, @Nullable String file,
                         @Nullable byte[] content) {
        /** Its size for a screen of this size. */
        public long size(int screenWidth, int screenHeight) {
            if (!relative) {
                return bytes;
            }
            long w = (long) Math.floor(screenWidth * (double) scaleX);
            long h = (long) Math.floor(screenHeight * (double) scaleY);
            return bytes * Math.max(0, w) * Math.max(0, h);
        }
    }

    /** Reads a pack file's bytes, or null if it is absent. */
    @FunctionalInterface
    public interface Files {
        @Nullable
        byte[] read(String path) throws IOException;
    }

    private final List<Buffer> buffers;

    private PackBuffers(List<Buffer> buffers) {
        this.buffers = Collections.unmodifiableList(buffers);
    }

    /** By index. */
    public List<Buffer> all() {
        return buffers;
    }

    public boolean isEmpty() {
        return buffers.isEmpty();
    }

    @Nullable
    public Buffer byIndex(int index) {
        for (Buffer buffer : buffers) {
            if (buffer.index == index) {
                return buffer;
            }
        }
        return null;
    }

    /** Bytes all buffers take on a screen of this size. */
    public long totalBytes(int screenWidth, int screenHeight) {
        long total = 0;
        for (Buffer buffer : buffers) {
            total += buffer.size(screenWidth, screenHeight);
        }
        return total;
    }

    /**
     * @param macros the macros {@code shaders.properties} was read with, for sizes written as a macro
     * @param files  the pack's files, for buffers that start from one
     */
    public static PackBuffers parse(PackProperties properties, Map<String, String> macros, Files files,
                                    Consumer<String> warnings) throws IOException {
        List<Buffer> buffers = new ArrayList<>();
        for (String name : properties.order("bufferObject.")) {
            String key = "bufferObject." + name;
            String value = properties.get(key);
            if (value == null) {
                continue;
            }
            int index;
            try {
                index = Integer.parseInt(name.strip());
            } catch (NumberFormatException e) {
                warnings.accept(key + ": the index is not a number; ignored");
                continue;
            }
            if (index < 0 || index > MAX_INDEX) {
                warnings.accept(key + ": buffer indices go from 0 to " + MAX_INDEX + "; ignored");
                continue;
            }
            Buffer buffer = parseOne(key, index, value, macros, files, warnings);
            if (buffer != null) {
                buffers.removeIf(b -> b.index == index); // a later line for the same index wins, as a property does
                buffers.add(buffer);
            }
        }
        buffers.sort(Comparator.comparingInt(Buffer::index));
        return buffers.isEmpty() ? NONE : new PackBuffers(buffers);
    }

    @Nullable
    private static Buffer parseOne(String key, int index, String value, Map<String, String> macros, Files files,
                                   Consumer<String> warnings) throws IOException {
        String[] parts = value.strip().split("\\s+");
        long bytes;
        try {
            bytes = (long) Double.parseDouble(PackImages.expand(parts[0], macros));
        } catch (NumberFormatException e) {
            warnings.accept(key + " = '" + value + "': the size is not a number; ignored");
            return null;
        }
        if (bytes < 1) {
            warnings.accept(key + ": the size must be at least 1 byte; ignored");
            return null;
        }
        switch (parts.length) {
            case 1 -> {
                return new Buffer(index, bytes, false, 0, 0, null, null);
            }
            case 2 -> {
                String path = parts[1].startsWith("/") ? parts[1].substring(1) : parts[1];
                byte[] content = files.read(path);
                if (content == null) {
                    warnings.accept(key + ": " + parts[1] + " not found in the pack; the buffer starts as zeros");
                    return new Buffer(index, bytes, false, 0, 0, parts[1], null);
                }
                if (content.length > bytes) {
                    warnings.accept(key + ": " + parts[1] + " (" + content.length + " bytes) does not fit in " + bytes
                            + " bytes; the buffer starts as zeros");
                    return new Buffer(index, bytes, false, 0, 0, parts[1], null);
                }
                return new Buffer(index, bytes, false, 0, 0, parts[1], content);
            }
            case 4 -> {
                boolean relative = Boolean.parseBoolean(parts[1]);
                try {
                    float x = Float.parseFloat(PackImages.expand(parts[2], macros));
                    float y = Float.parseFloat(PackImages.expand(parts[3], macros));
                    if (relative && (!(x > 0) || !(y > 0))) {
                        warnings.accept(key + ": scales must be above 0; ignored");
                        return null;
                    }
                    return new Buffer(index, bytes, relative, x, y, null, null);
                } catch (NumberFormatException e) {
                    warnings.accept(key + " = '" + value + "': a scale is not a number; ignored");
                    return null;
                }
            }
            default -> {
                warnings.accept(key + " = '" + value + "': expected a size, a size and a file, or a size, relative and two"
                        + " scales; ignored");
                return null;
            }
        }
    }
}
