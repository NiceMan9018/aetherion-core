package com.NiceMan9018.AetherionCore.aetherion_core.shader.pack;

import java.io.Closeable;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import javax.annotation.Nullable;

/**
 * Read access to a shader pack's {@code shaders/} folder, from a directory or a zip. Paths are
 * relative to that folder, use '/', and are normalised ({@code lib/../x.glsl} → {@code x.glsl});
 * a path that would leave the folder reads as absent.
 */
public abstract sealed class ShaderPackSource implements Closeable {
    private final String name;

    private ShaderPackSource(String name) {
        this.name = name;
    }

    /** The pack's file or folder name, e.g. {@code MyPack.zip}. */
    public String name() {
        return name;
    }

    /**
     * Opens a pack: a directory holding {@code shaders/}, or a zip holding {@code shaders/} at its
     * root or under one top-level folder.
     */
    public static ShaderPackSource open(Path path) throws IOException {
        String name = path.getFileName().toString();
        if (Files.isDirectory(path)) {
            Path shaders = path.resolve("shaders");
            if (!Files.isDirectory(shaders)) {
                throw new IOException(name + " has no shaders/ folder");
            }
            return new Directory(name, shaders);
        }
        if (Files.isRegularFile(path) && name.toLowerCase(java.util.Locale.ROOT).endsWith(".zip")) {
            return Zip.open(name, path);
        }
        throw new IOException(name + " is neither a folder nor a .zip");
    }

    /** True if {@code path} looks like a pack without opening it fully (for listing). */
    public static boolean looksLikePack(Path path) {
        if (Files.isDirectory(path)) {
            return Files.isDirectory(path.resolve("shaders"));
        }
        return Files.isRegularFile(path) && path.getFileName().toString().toLowerCase(java.util.Locale.ROOT).endsWith(".zip");
    }

    /** Reads a text file (UTF-8, line endings normalised to '\n'). */
    public final Optional<String> read(String path) throws IOException {
        String normal = normalize(path);
        if (normal == null) {
            return Optional.empty();
        }
        byte[] bytes = readBytes(normal);
        if (bytes == null) {
            return Optional.empty();
        }
        String text = new String(bytes, StandardCharsets.UTF_8);
        if (!text.isEmpty() && text.charAt(0) == '\uFEFF') {
            text = text.substring(1);
        }
        return Optional.of(text.replace("\r\n", "\n").replace('\r', '\n'));
    }

    /** Reads a file's bytes (an image), or null if it is absent. */
    @Nullable
    public final byte[] readBinary(String path) throws IOException {
        String normal = normalize(path);
        return normal == null ? null : readBytes(normal);
    }

    public final boolean exists(String path) {
        String normal = normalize(path);
        return normal != null && existsNormalized(normal);
    }

    @Nullable
    protected abstract byte[] readBytes(String normalizedPath) throws IOException;

    protected abstract boolean existsNormalized(String normalizedPath);

    /**
     * Resolves '.', '..' and duplicate slashes. Returns null for a path that climbs above the root.
     */
    @Nullable
    public static String normalize(String path) {
        Deque<String> parts = new ArrayDeque<>();
        for (String part : path.replace('\\', '/').split("/")) {
            if (part.isEmpty() || part.equals(".")) {
                continue;
            }
            if (part.equals("..")) {
                if (parts.isEmpty()) {
                    return null;
                }
                parts.removeLast();
            } else {
                parts.addLast(part);
            }
        }
        return String.join("/", parts);
    }

    /** Parent folder of a normalised path ("" for the root). */
    public static String parent(String normalizedPath) {
        int slash = normalizedPath.lastIndexOf('/');
        return slash < 0 ? "" : normalizedPath.substring(0, slash);
    }

    static final class Directory extends ShaderPackSource {
        private final Path root;

        Directory(String name, Path root) {
            super(name);
            this.root = root;
        }

        @Override
        protected byte[] readBytes(String path) throws IOException {
            Path file = root.resolve(path);
            return Files.isRegularFile(file) ? Files.readAllBytes(file) : null;
        }

        @Override
        protected boolean existsNormalized(String path) {
            return Files.isRegularFile(root.resolve(path));
        }

        @Override
        public void close() {
        }
    }

    static final class Zip extends ShaderPackSource {
        private final ZipFile zip;
        /** Normalised path below shaders/ → entry. */
        private final Map<String, ZipEntry> entries;

        private Zip(String name, ZipFile zip, Map<String, ZipEntry> entries) {
            super(name);
            this.zip = zip;
            this.entries = entries;
        }

        static Zip open(String name, Path path) throws IOException {
            ZipFile zip = new ZipFile(path.toFile());
            try {
                String prefix = findShadersPrefix(zip);
                if (prefix == null) {
                    throw new IOException(name + " has no shaders/ folder");
                }
                Map<String, ZipEntry> entries = new HashMap<>();
                var it = zip.entries();
                while (it.hasMoreElements()) {
                    ZipEntry entry = it.nextElement();
                    String entryName = entry.getName().replace('\\', '/');
                    if (!entry.isDirectory() && entryName.startsWith(prefix)) {
                        String normal = normalize(entryName.substring(prefix.length()));
                        if (normal != null && !normal.isEmpty()) {
                            entries.put(normal, entry);
                        }
                    }
                }
                return new Zip(name, zip, entries);
            } catch (IOException | RuntimeException e) {
                zip.close();
                throw e;
            }
        }

        /** "shaders/" or "TopFolder/shaders/": the shallowest folder called shaders. */
        @Nullable
        private static String findShadersPrefix(ZipFile zip) {
            String best = null;
            var it = zip.entries();
            while (it.hasMoreElements()) {
                String entryName = it.nextElement().getName().replace('\\', '/');
                int index;
                if (entryName.startsWith("shaders/")) {
                    index = 0;
                } else {
                    int nested = entryName.indexOf("/shaders/");
                    // Only directly under one top-level folder.
                    if (nested < 0 || entryName.substring(0, nested).contains("/")) {
                        continue;
                    }
                    index = nested + 1;
                }
                String prefix = entryName.substring(0, index) + "shaders/";
                if (best == null || prefix.length() < best.length()) {
                    best = prefix;
                }
            }
            return best;
        }

        @Override
        protected byte[] readBytes(String path) throws IOException {
            ZipEntry entry = entries.get(path);
            if (entry == null) {
                return null;
            }
            try (InputStream in = zip.getInputStream(entry)) {
                return in.readAllBytes();
            }
        }

        @Override
        protected boolean existsNormalized(String path) {
            return entries.containsKey(path);
        }

        @Override
        public void close() throws IOException {
            zip.close();
        }
    }
}
