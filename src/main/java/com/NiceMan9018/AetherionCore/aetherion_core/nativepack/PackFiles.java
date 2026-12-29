package com.NiceMan9018.AetherionCore.aetherion_core.nativepack;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.HashMap;
import java.util.Map;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import javax.annotation.Nullable;

/**
 * The text files of a pack in Aetherion's own format: a folder, or a zip with the same content, that has
 * {@value #MANIFEST} at its root. Everything is read at once, so a pack edited while it loads cannot mix.
 */
final class PackFiles {
    static final String MANIFEST = "aetherion.pack.json";
    /** More than any sensible pack; keeps a wrong zip from filling the memory. */
    private static final long MAX_TEXT_BYTES = 32L << 20;

    private final Map<String, String> texts;

    private PackFiles(Map<String, String> texts) {
        this.texts = texts;
    }

    /** Whether {@code path} is a pack of this format; cheap enough for listing a folder. */
    static boolean isPack(Path path) {
        if (Files.isDirectory(path)) {
            return Files.isRegularFile(path.resolve(MANIFEST));
        }
        if (!path.getFileName().toString().toLowerCase(java.util.Locale.ROOT).endsWith(".zip")) {
            return false;
        }
        try {
            FileTime changed = Files.getLastModifiedTime(path);
            Seen seen = ZIPS.get(path);
            if (seen == null || !seen.changed.equals(changed)) {
                try (ZipFile zip = new ZipFile(path.toFile())) {
                    seen = new Seen(changed, zip.getEntry(MANIFEST) != null);
                }
                ZIPS.put(path, seen);
            }
            return seen.pack;
        } catch (IOException e) {
            return false;
        }
    }

    private record Seen(FileTime changed, boolean pack) {
    }

    /** Zips looked into already: the menu lists the folder once a second. */
    private static final Map<Path, Seen> ZIPS = new java.util.concurrent.ConcurrentHashMap<>();

    /** Only the manifest, for listing a pack's modes. */
    static String readManifest(Path path) throws IOException {
        if (Files.isDirectory(path)) {
            return Files.readString(path.resolve(MANIFEST));
        }
        try (ZipFile zip = new ZipFile(path.toFile())) {
            ZipEntry entry = zip.getEntry(MANIFEST);
            if (entry == null) {
                throw new IOException("no " + MANIFEST);
            }
            return new String(zip.getInputStream(entry).readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    static PackFiles read(Path path) throws IOException {
        Map<String, String> texts = new HashMap<>();
        long total = 0;
        if (Files.isDirectory(path)) {
            try (Stream<Path> files = Files.walk(path)) {
                for (Path file : (Iterable<Path>) files::iterator) {
                    String name = path.relativize(file).toString().replace('\\', '/');
                    if (Files.isRegularFile(file) && isText(name)) {
                        String text = Files.readString(file);
                        texts.put(name, text);
                        total = checkSize(total + text.length());
                    }
                }
            }
        } else {
            try (ZipFile zip = new ZipFile(path.toFile())) {
                for (ZipEntry entry : (Iterable<ZipEntry>) zip.stream().map(e -> (ZipEntry) e)::iterator) {
                    String name = entry.getName().replace('\\', '/'); // some tools for Windows write them so
                    if (!entry.isDirectory() && isText(name)) {
                        byte[] bytes = zip.getInputStream(entry).readNBytes((int) MAX_TEXT_BYTES);
                        texts.put(name, new String(bytes, StandardCharsets.UTF_8));
                        total = checkSize(total + bytes.length);
                    }
                }
            }
        }
        if (!texts.containsKey(MANIFEST)) {
            throw new IOException("no " + MANIFEST);
        }
        return new PackFiles(texts);
    }

    /** For tests. */
    static PackFiles of(Map<String, String> texts) {
        return new PackFiles(new HashMap<>(texts));
    }

    private static long checkSize(long total) throws IOException {
        if (total > MAX_TEXT_BYTES) {
            throw new IOException("more than " + (MAX_TEXT_BYTES >> 20) + " MiB of text");
        }
        return total;
    }

    private static boolean isText(String name) {
        return name.equals(MANIFEST) || name.endsWith(".glsl") || name.endsWith(".vert") || name.endsWith(".frag")
                || name.endsWith(".comp") || name.startsWith("lang/") && name.endsWith(".json");
    }

    @Nullable
    String text(String name) {
        return texts.get(name);
    }
}
