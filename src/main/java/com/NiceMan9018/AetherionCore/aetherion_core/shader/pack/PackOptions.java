package com.NiceMan9018.AetherionCore.aetherion_core.shader.pack;

import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import javax.annotation.Nullable;

/**
 * The options a pack declares and the values chosen for them. Discovery scans raw source files;
 * {@link #rewrite} applies the chosen values to a source line the way the pack author would by
 * editing the file (uncommenting a define, changing a value).
 */
public final class PackOptions {
    static final Pattern TOGGLE = Pattern.compile("^\\s*(//)?\\s*#define\\s+([A-Za-z_]\\w*)\\s*(//.*)?$");
    static final Pattern DEFINE = Pattern.compile("^\\s*#define\\s+([A-Za-z_]\\w*)\\s+([^\\s/]+)\\s*(//.*)?$");
    static final Pattern CONST = Pattern.compile(
            "^\\s*const\\s+(int|float)\\s+([A-Za-z_]\\w*)\\s*=\\s*([^;\\s]+)\\s*;\\s*(//.*)?$");
    private static final Pattern VALUE_LIST = Pattern.compile("\\[([^\\]]*)\\]");
    private static final Pattern IFDEF = Pattern.compile("^\\s*#\\s*(?:ifdef|ifndef)\\s+([A-Za-z_]\\w*)");
    private static final Pattern DEFINED = Pattern.compile("defined\\s*\\(?\\s*([A-Za-z_]\\w*)");
    private static final Pattern IFNDEF = Pattern.compile("^\\s*#\\s*ifndef\\s+([A-Za-z_]\\w*)");

    private final Map<String, ShaderOption> options;
    /** Values that differ from the default. */
    private final Map<String, String> changed = new TreeMap<>();

    private PackOptions(Map<String, ShaderOption> options) {
        this.options = options;
    }

    public static PackOptions empty() {
        return new PackOptions(Map.of());
    }

    /**
     * Finds options in the given files (path → raw text, in a stable order).
     *
     * @param warnings receives conflicting definitions
     */
    public static PackOptions discover(Map<String, String> files, Consumer<String> warnings) {
        Set<String> testedNames = new HashSet<>();
        Set<String> guardNames = new HashSet<>();
        for (String text : files.values()) {
            String previousDirective = null;
            for (String line : GlslPreprocessor.lines(text)) {
                if (line.stripLeading().startsWith("#")) {
                    Matcher ifdef = IFDEF.matcher(line);
                    if (ifdef.find()) {
                        testedNames.add(ifdef.group(1));
                    }
                    Matcher defined = DEFINED.matcher(line);
                    while (defined.find()) {
                        testedNames.add(defined.group(1));
                    }
                    // "#ifndef X" directly followed by "#define X" is an include guard, not an option.
                    Matcher define = TOGGLE.matcher(line);
                    if (previousDirective != null && define.matches() && define.group(1) == null) {
                        Matcher ifndef = IFNDEF.matcher(previousDirective);
                        if (ifndef.find() && ifndef.group(1).equals(define.group(2))) {
                            guardNames.add(define.group(2));
                        }
                    }
                    previousDirective = line;
                } else if (!line.isBlank()) {
                    previousDirective = null;
                }
            }
        }

        Map<String, ShaderOption> found = new LinkedHashMap<>();
        for (Map.Entry<String, String> file : files.entrySet()) {
            for (String line : GlslPreprocessor.lines(file.getValue())) {
                ShaderOption option = parse(line, file.getKey(), testedNames, guardNames);
                if (option == null) {
                    continue;
                }
                ShaderOption existing = found.putIfAbsent(option.name(), option);
                if (existing != null && (existing.kind() != option.kind()
                        || !existing.defaultValue().equals(option.defaultValue()))) {
                    warnings.accept("Option " + option.name() + " is defined differently in " + existing.file()
                            + " and " + option.file() + "; using the first");
                }
            }
        }
        return new PackOptions(Collections.unmodifiableMap(found));
    }

    @Nullable
    private static ShaderOption parse(String line, String file, Set<String> testedNames, Set<String> guardNames) {
        Matcher toggle = TOGGLE.matcher(line);
        if (toggle.matches()) {
            String name = toggle.group(2);
            if (!testedNames.contains(name) || guardNames.contains(name)) {
                return null;
            }
            return new ShaderOption(name, ShaderOption.Kind.TOGGLE, toggle.group(1) == null ? "true" : "false",
                    List.of(), file, commentText(toggle.group(3)));
        }
        Matcher define = DEFINE.matcher(line);
        if (define.matches()) {
            List<String> values = valueList(define.group(3));
            if (values == null) {
                return null;
            }
            return valued(define.group(1), ShaderOption.Kind.DEFINE, define.group(2), values, file, define.group(3));
        }
        Matcher constant = CONST.matcher(line);
        if (constant.matches()) {
            List<String> values = valueList(constant.group(4));
            if (values == null) {
                return null;
            }
            return valued(constant.group(2), ShaderOption.Kind.CONST, constant.group(3), values, file,
                    constant.group(4));
        }
        return null;
    }

    private static ShaderOption valued(String name, ShaderOption.Kind kind, String value, List<String> values,
                                       String file, String comment) {
        List<String> allowed = new ArrayList<>(values);
        if (!allowed.contains(value)) {
            allowed.add(0, value);
        }
        return new ShaderOption(name, kind, value, List.copyOf(allowed), file, commentText(comment));
    }

    @Nullable
    private static List<String> valueList(@Nullable String comment) {
        if (comment == null) {
            return null;
        }
        Matcher list = VALUE_LIST.matcher(comment);
        if (!list.find()) {
            return null;
        }
        List<String> values = new ArrayList<>();
        for (String value : list.group(1).trim().split("\\s+")) {
            if (!value.isEmpty()) {
                values.add(value);
            }
        }
        return values.isEmpty() ? null : values;
    }

    private static String commentText(@Nullable String comment) {
        if (comment == null) {
            return "";
        }
        return VALUE_LIST.matcher(comment.substring(2)).replaceAll("").strip();
    }

    // ---- values --------------------------------------------------------------------------------

    public Map<String, ShaderOption> all() {
        return options;
    }

    @Nullable
    public ShaderOption get(String name) {
        return options.get(name);
    }

    public String value(String name) {
        ShaderOption option = options.get(name);
        if (option == null) {
            throw new IllegalArgumentException("No option " + name);
        }
        return changed.getOrDefault(name, option.defaultValue());
    }

    public boolean isOn(String name) {
        return value(name).equals("true");
    }

    /** Sets a value; returns false (and changes nothing) if the option or value is unknown. */
    public boolean set(String name, String value) {
        ShaderOption option = options.get(name);
        if (option == null || !option.accepts(value)) {
            return false;
        }
        if (value.equals(option.defaultValue())) {
            changed.remove(name);
        } else {
            changed.put(name, value);
        }
        return true;
    }

    public Map<String, String> changedValues() {
        return Collections.unmodifiableMap(changed);
    }

    /**
     * Macros the options contribute to {@code shaders.properties} preprocessing: enabled toggles as
     * empty defines, define options with their value. Const options are not macros.
     */
    public Map<String, String> macros() {
        Map<String, String> out = new LinkedHashMap<>();
        for (ShaderOption option : options.values()) {
            switch (option.kind()) {
                case TOGGLE -> {
                    if (isOn(option.name())) {
                        out.put(option.name(), "");
                    }
                }
                case DEFINE -> out.put(option.name(), value(option.name()));
                case CONST -> {
                }
            }
        }
        return out;
    }

    /** Applies the chosen values to one source line (unchanged if it defines no changed option). */
    public String rewrite(String line) {
        if (changed.isEmpty() || line.indexOf('#') < 0 && !line.contains("const")) {
            return line;
        }
        Matcher toggle = TOGGLE.matcher(line);
        if (toggle.matches()) {
            ShaderOption option = options.get(toggle.group(2));
            if (option != null && option.isToggle() && changed.containsKey(option.name())) {
                String tail = toggle.group(3) == null ? "" : " " + toggle.group(3);
                return (isOn(option.name()) ? "#define " : "//#define ") + option.name() + tail;
            }
            return line;
        }
        Matcher define = DEFINE.matcher(line);
        if (define.matches()) {
            ShaderOption option = options.get(define.group(1));
            if (option != null && option.kind() == ShaderOption.Kind.DEFINE && changed.containsKey(option.name())) {
                return line.substring(0, define.start(2)) + value(option.name()) + line.substring(define.end(2));
            }
            return line;
        }
        Matcher constant = CONST.matcher(line);
        if (constant.matches()) {
            ShaderOption option = options.get(constant.group(2));
            if (option != null && option.kind() == ShaderOption.Kind.CONST && changed.containsKey(option.name())) {
                return line.substring(0, constant.start(3)) + value(option.name()) + line.substring(constant.end(3));
            }
        }
        return line;
    }

    // ---- persistence: shaderpacks/<pack>.txt, NAME=value per changed option --------------------

    /** Reads saved values; unknown names and rejected values are reported and skipped. */
    public static Map<String, String> load(Path file) throws IOException {
        Map<String, String> out = new LinkedHashMap<>();
        if (!Files.isRegularFile(file)) {
            return out;
        }
        Properties properties = new Properties();
        try (Reader reader = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
            properties.load(reader);
        }
        for (String name : properties.stringPropertyNames()) {
            out.put(name, properties.getProperty(name).strip());
        }
        return out;
    }

    /** Applies saved values; returns the names that could not be applied. */
    public List<String> applyAll(Map<String, String> values) {
        List<String> rejected = new ArrayList<>();
        for (Map.Entry<String, String> entry : values.entrySet()) {
            if (!set(entry.getKey(), entry.getValue())) {
                rejected.add(entry.getKey() + "=" + entry.getValue());
            }
        }
        return rejected;
    }

    public void save(Path file) throws IOException {
        write(file, changed);
    }

    /** Writes NAME=value lines (an empty map leaves an empty file). */
    public static void write(Path file, Map<String, String> values) throws IOException {
        Files.createDirectories(file.getParent());
        try (Writer writer = Files.newBufferedWriter(file, StandardCharsets.UTF_8)) {
            for (Map.Entry<String, String> entry : new TreeMap<>(values).entrySet()) {
                writer.write(entry.getKey() + "=" + entry.getValue() + "\n");
            }
        }
    }
}
