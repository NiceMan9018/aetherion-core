package com.NiceMan9018.AetherionCore.aetherion_core.shader.pack;

import java.io.IOException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import javax.annotation.Nullable;

/**
 * Builds one compilable source from a program file: inlines {@code #include}s (absolute paths are
 * relative to {@code shaders/}, others to the including file), applies option values, and marks
 * each file with {@code #line <n> <file index>} so compiler errors can be mapped back
 * ({@link Assembled#files()} is the index table). {@code #line} is only written after
 * {@code #version}, where GLSL allows it.
 */
public final class SourceAssembler {
    private static final Pattern INCLUDE = Pattern.compile("^\\s*#\\s*include\\s+[\"<]([^\">]+)[\">]");
    private static final Pattern VERSION = Pattern.compile("^\\s*#\\s*version\\b");
    private static final int MAX_DEPTH = 64;

    /** @param files index → path, as used in the {@code #line} markers */
    public record Assembled(String text, List<String> files) {
    }

    /** Thrown when a program cannot be assembled (missing include, include cycle). */
    public static final class AssemblyException extends Exception {
        public AssemblyException(String message) {
            super(message);
        }
    }

    private final ShaderPackSource source;
    @Nullable
    private final PackOptions options;
    /** Every file read (path → raw text), across all assemble calls; used for option discovery. */
    private final Map<String, String> rawFiles = new LinkedHashMap<>();

    public SourceAssembler(ShaderPackSource source, @Nullable PackOptions options) {
        this.source = source;
        this.options = options;
    }

    public Map<String, String> rawFiles() {
        return rawFiles;
    }

    public Assembled assemble(String path) throws AssemblyException, IOException {
        String normal = ShaderPackSource.normalize(path);
        if (normal == null) {
            throw new AssemblyException("Bad path " + path);
        }
        StringBuilder out = new StringBuilder();
        List<String> files = new ArrayList<>();
        boolean[] versionSeen = {false};
        append(normal, out, files, new ArrayDeque<>(), versionSeen);
        return new Assembled(out.toString(), List.copyOf(files));
    }

    private void append(String path, StringBuilder out, List<String> files, Deque<String> stack, boolean[] versionSeen)
            throws AssemblyException, IOException {
        if (stack.contains(path)) {
            throw new AssemblyException("Include cycle: " + String.join(" -> ", stack.reversed()) + " -> " + path);
        }
        if (stack.size() >= MAX_DEPTH) {
            throw new AssemblyException("Includes nested deeper than " + MAX_DEPTH + " at " + path);
        }
        String text = rawFiles.get(path);
        if (text == null) {
            text = source.read(path).orElse(null);
            if (text == null) {
                throw new AssemblyException(stack.isEmpty() ? "Missing file " + path
                        : "Missing include " + path + " (from " + stack.peek() + ")");
            }
            rawFiles.put(path, text);
        }
        int fileIndex = files.indexOf(path);
        if (fileIndex < 0) {
            fileIndex = files.size();
            files.add(path);
        }
        stack.push(path);
        List<String> lines = GlslPreprocessor.lines(text);
        if (versionSeen[0]) {
            out.append("#line 1 ").append(fileIndex).append('\n');
        }
        for (int i = 0; i < lines.size(); i++) {
            String line = lines.get(i);
            Matcher include = INCLUDE.matcher(line);
            if (include.find()) {
                String target = include.group(1).strip();
                String resolved = target.startsWith("/")
                        ? ShaderPackSource.normalize(target)
                        : ShaderPackSource.normalize(ShaderPackSource.parent(path) + "/" + target);
                if (resolved == null) {
                    throw new AssemblyException("Include " + target + " leaves the shaders folder (in " + path + ")");
                }
                append(resolved, out, files, stack, versionSeen);
                if (versionSeen[0]) {
                    out.append("#line ").append(i + 2).append(' ').append(fileIndex).append('\n');
                }
                continue;
            }
            out.append(options == null ? line : options.rewrite(line)).append('\n');
            if (!versionSeen[0] && VERSION.matcher(line).find()) {
                versionSeen[0] = true;
                out.append("#line ").append(i + 2).append(' ').append(fileIndex).append('\n');
            }
        }
        stack.pop();
    }
}
