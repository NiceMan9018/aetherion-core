package com.NiceMan9018.AetherionCore.aetherion_core.nativepack;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import javax.annotation.Nullable;

/**
 * Puts one shader stage together: version, defines, the engine's declarations, then the pack's file with its
 * {@code #include "path"} lines replaced. A file is included once per stage however often it is asked for. Paths
 * start at the pack's root. Remembers which file every line came from, for readable compiler messages.
 *
 * <p>GLSL 3.30 on every graphics card, so that whatever runs on a new one runs on an old one too.
 */
final class ShaderText {
    private static final Pattern INCLUDE = Pattern.compile("^\\s*#\\s*include\\s+\"([^\"]+)\"\\s*(//.*)?$");
    private static final Pattern LOG_PLACE = Pattern.compile("(?m)^(?:(ERROR|WARNING): )?(\\d+)[(:](\\d+)\\)?");
    private static final Map<String, String> ENGINE_FILES = new java.util.concurrent.ConcurrentHashMap<>();

    /** A finished stage: its text and the names behind the source numbers in compiler messages. */
    record Assembled(String text, List<String> files) {
        /** Compiler messages with {@code file:line} in front instead of numbers. */
        String readable(String log) {
            Matcher matcher = LOG_PLACE.matcher(log);
            StringBuilder out = new StringBuilder();
            while (matcher.find()) {
                int file = Integer.parseInt(matcher.group(2));
                matcher.appendReplacement(out, Matcher.quoteReplacement(
                        (file < files.size() ? files.get(file) : "?") + ":" + matcher.group(3)));
            }
            return matcher.appendTail(out).toString();
        }
    }

    private final PackFiles files;
    private final StringBuilder text = new StringBuilder("#version 330 core\n#define AETHERION 1\n");
    private final List<String> names = new ArrayList<>(List.of("(generated)"));
    private final List<String> including = new ArrayList<>();

    ShaderText(PackFiles files, Map<String, String> defines) {
        this.files = files;
        define(defines);
    }

    ShaderText define(Map<String, String> defines) {
        defines.forEach((name, value) -> text.append("#define ").append(name).append(' ').append(value).append('\n'));
        return this;
    }

    ShaderText define(String name) {
        text.append("#define ").append(name).append(" 1\n");
        return this;
    }

    ShaderText line(String line) {
        text.append(line).append('\n');
        return this;
    }

    /** One of the engine's own GLSL files, from the mod's resources. */
    ShaderText engine(String name) {
        String source = ENGINE_FILES.computeIfAbsent(name, ShaderText::readEngineFile);
        text.append("#line 1 ").append(names.size()).append('\n').append(source).append('\n');
        names.add("<aetherion>/" + name);
        return this;
    }

    /** A stage that is the engine's alone. */
    Assembled engineFile(String name) {
        engine(name);
        return done();
    }

    Assembled file(String path) {
        append(path, null);
        return done();
    }

    Assembled done() {
        return new Assembled(text.toString(), List.copyOf(names));
    }

    private void append(String path, @Nullable String from) {
        String source = files.text(path);
        if (source == null) {
            throw new IllegalArgumentException((from == null ? "" : from + ": ") + "there is no file " + path);
        }
        including.add(path);
        int number = names.size();
        names.add(path);
        text.append("#line 1 ").append(number).append('\n');
        int line = 0;
        for (String content : source.split("\r?\n", -1)) {
            line++;
            Matcher include = INCLUDE.matcher(content);
            if (!include.matches()) {
                text.append(content).append('\n');
                continue;
            }
            if (including.contains(include.group(1))) {
                text.append('\n'); // there already
                continue;
            }
            append(include.group(1), path + ":" + line);
            text.append("#line ").append(line + 1).append(' ').append(number).append('\n');
        }
    }

    private static String readEngineFile(String name) {
        try (InputStream in = ShaderText.class.getResourceAsStream("/assets/aetherion_core/shaders/pack/" + name)) {
            if (in == null) {
                throw new IllegalStateException("missing resource " + name);
            }
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new IllegalStateException("cannot read " + name, e);
        }
    }
}
