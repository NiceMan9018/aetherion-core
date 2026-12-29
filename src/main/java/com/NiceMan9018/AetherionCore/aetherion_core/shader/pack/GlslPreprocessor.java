package com.NiceMan9018.AetherionCore.aetherion_core.shader.pack;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

/**
 * The conditional part of a C preprocessor: {@code #define #undef #if #ifdef #ifndef #elif #else
 * #endif}. Used to read {@code shaders.properties} and to find the directives a program actually
 * uses (those in inactive {@code #if} branches don't count). The GLSL compiler still preprocesses
 * the real source itself; this output is only read, never compiled.
 * <p>
 * Inactive lines and conditional/define lines become empty lines, so line numbers are kept. Other
 * directives ({@code #version}, {@code #extension}, {@code #line}, ...) pass through. Lines inside
 * block comments are never directives.
 */
public final class GlslPreprocessor {
    private static final class Frame {
        final boolean parentActive;
        boolean taken;
        boolean active;
        boolean sawElse;

        Frame(boolean parentActive, boolean active) {
            this.parentActive = parentActive;
            this.active = active;
            this.taken = active;
        }
    }

    /** Object-like macros: name → value text ("" for {@code #define X}). Function-like: value is null. */
    private final Map<String, String> macros = new LinkedHashMap<>();
    private final Consumer<String> warnings;
    /** Whether active ordinary lines get their object-like macros replaced (properties files). */
    private boolean expandText;

    public GlslPreprocessor(Map<String, String> initial, Consumer<String> warnings) {
        macros.putAll(initial);
        this.warnings = warnings;
    }

    /**
     * Also replaces object-like macros in active ordinary lines, as Iris does when it reads
     * {@code shaders.properties} ({@code size.buffer.colortex1 = REFLECTION_RES REFLECTION_RES}
     * becomes {@code 0.5 0.5}). Program sources are never expanded: their output is only read.
     */
    public GlslPreprocessor expandingText() {
        expandText = true;
        return this;
    }

    /** The macros in effect after the last {@link #process}. */
    public Map<String, String> macros() {
        return macros;
    }

    public PackExpression.Resolver resolver() {
        return new PackExpression.Resolver() {
            @Override
            public boolean isDefined(String name) {
                return macros.containsKey(name);
            }

            @Override
            public String valueOf(String name) {
                return macros.get(name);
            }
        };
    }

    public String process(String source) {
        String[] lines = source.split("\n", -1);
        StringBuilder out = new StringBuilder(source.length());
        Deque<Frame> stack = new ArrayDeque<>();
        boolean inBlockComment = false;
        for (int i = 0; i < lines.length; i++) {
            String line = lines[i];
            int consumed = 0;
            boolean directive = !inBlockComment && line.stripLeading().startsWith("#");
            if (directive) {
                // Join backslash continuations.
                StringBuilder joined = new StringBuilder(line);
                while (endsWithBackslash(joined) && i + consumed + 1 < lines.length) {
                    joined.setLength(joined.length() - 1);
                    consumed++;
                    joined.append(' ').append(lines[i + consumed]);
                }
                line = joined.toString();
            }
            boolean active = stack.isEmpty() || stack.peek().active;
            if (directive) {
                String body = line.stripLeading().substring(1).strip();
                String keyword = keyword(body);
                String rest = body.substring(keyword.length()).strip();
                boolean handled = true;
                switch (keyword) {
                    case "ifdef", "ifndef" -> {
                        String name = firstWord(rest);
                        boolean value = macros.containsKey(name) == keyword.equals("ifdef");
                        stack.push(new Frame(active, active && value));
                    }
                    case "if" -> stack.push(new Frame(active, active && condition(rest, i)));
                    case "elif" -> {
                        Frame frame = stack.peek();
                        if (frame == null) {
                            warnings.accept("line " + (i + 1) + ": #elif without #if");
                        } else {
                            boolean value = frame.parentActive && !frame.taken && condition(rest, i);
                            frame.active = value;
                            frame.taken |= value;
                        }
                    }
                    case "else" -> {
                        Frame frame = stack.peek();
                        if (frame == null || frame.sawElse) {
                            warnings.accept("line " + (i + 1) + ": unexpected #else");
                        } else {
                            frame.sawElse = true;
                            frame.active = frame.parentActive && !frame.taken;
                            frame.taken = true;
                        }
                    }
                    case "endif" -> {
                        if (stack.isEmpty()) {
                            warnings.accept("line " + (i + 1) + ": #endif without #if");
                        } else {
                            stack.pop();
                        }
                    }
                    case "define" -> {
                        if (active) {
                            define(rest);
                        }
                    }
                    case "undef" -> {
                        if (active) {
                            macros.remove(firstWord(rest));
                        }
                    }
                    default -> handled = false;
                }
                if (handled || !active) {
                    out.append('\n');
                } else {
                    out.append(line).append('\n');
                }
            } else {
                if (active) {
                    out.append(expandText && !inBlockComment ? expand(line, Set.of()) : line);
                }
                out.append('\n');
                inBlockComment = blockCommentState(line, inBlockComment);
            }
            for (int k = 0; k < consumed; k++) {
                out.append('\n');
            }
            i += consumed;
        }
        if (!stack.isEmpty()) {
            warnings.accept(stack.size() + " unterminated #if block(s)");
        }
        out.setLength(Math.max(0, out.length() - 1)); // split kept a trailing segment
        return out.toString();
    }

    /**
     * Replaces object-like macros in one line, rescanning each replacement with that macro turned
     * off (no endless recursion). Text after {@code //}, inside a block comment on the line, inside
     * a string literal, and inside a number ({@code 2D}, {@code 1e5}) is left alone.
     */
    String expand(String line, Set<String> disabled) {
        StringBuilder out = new StringBuilder(line.length());
        int n = line.length();
        int i = 0;
        while (i < n) {
            char c = line.charAt(i);
            if (c == '/' && i + 1 < n && line.charAt(i + 1) == '/') {
                out.append(line, i, n);
                break;
            }
            if (c == '/' && i + 1 < n && line.charAt(i + 1) == '*') {
                int end = line.indexOf("*/", i + 2);
                int stop = end < 0 ? n : end + 2;
                out.append(line, i, stop);
                i = stop;
                continue;
            }
            if (c == '"') {
                int j = i + 1;
                while (j < n && line.charAt(j) != '"') {
                    j += line.charAt(j) == '\\' ? 2 : 1;
                }
                int stop = Math.min(n, j + 1);
                out.append(line, i, stop);
                i = stop;
                continue;
            }
            if (Character.isDigit(c) || c == '.' && i + 1 < n && Character.isDigit(line.charAt(i + 1))) {
                int j = i + 1;
                while (j < n) {
                    char d = line.charAt(j);
                    if (Character.isLetterOrDigit(d) || d == '_' || d == '.') {
                        j++;
                    } else if ((d == '+' || d == '-') && "eEpP".indexOf(line.charAt(j - 1)) >= 0) {
                        j++;
                    } else {
                        break;
                    }
                }
                out.append(line, i, j);
                i = j;
                continue;
            }
            if (Character.isLetter(c) || c == '_') {
                int j = i + 1;
                while (j < n && (Character.isLetterOrDigit(line.charAt(j)) || line.charAt(j) == '_')) {
                    j++;
                }
                String name = line.substring(i, j);
                String value = disabled.contains(name) ? null : macros.get(name);
                if (value != null) {
                    Set<String> inner = new HashSet<>(disabled);
                    inner.add(name);
                    out.append(expand(value, inner));
                } else {
                    out.append(name);
                }
                i = j;
                continue;
            }
            out.append(c);
            i++;
        }
        return out.toString();
    }

    private boolean condition(String expression, int line) {
        try {
            return PackExpression.isTrue(expression, resolver());
        } catch (PackExpression.ParseException e) {
            warnings.accept("line " + (line + 1) + ": cannot evaluate '#if " + expression + "' (" + e.getMessage()
                    + "); treated as false");
            return false;
        }
    }

    private void define(String rest) {
        String name = firstWord(rest);
        if (name.isEmpty()) {
            return;
        }
        String after = rest.substring(name.length());
        if (after.startsWith("(")) {
            macros.put(name, null); // function-like: defined, but not expandable here
            return;
        }
        macros.put(name, stripComment(after).strip());
    }

    /** Removes a trailing // or /* comment from a directive's value. */
    static String stripComment(String text) {
        int line = text.indexOf("//");
        int block = text.indexOf("/*");
        int cut = line < 0 ? block : block < 0 ? line : Math.min(line, block);
        return cut < 0 ? text : text.substring(0, cut);
    }

    private static boolean endsWithBackslash(CharSequence text) {
        int end = text.length() - 1;
        while (end >= 0 && (text.charAt(end) == ' ' || text.charAt(end) == '\t')) {
            end--;
        }
        return end >= 0 && text.charAt(end) == '\\';
    }

    private static String keyword(String body) {
        int end = 0;
        while (end < body.length() && Character.isLetter(body.charAt(end))) {
            end++;
        }
        return body.substring(0, end);
    }

    static String firstWord(String text) {
        int end = 0;
        while (end < text.length() && (Character.isLetterOrDigit(text.charAt(end)) || text.charAt(end) == '_')) {
            end++;
        }
        return text.substring(0, end);
    }

    /** Whether a block comment is still open at the end of {@code line}. */
    static boolean blockCommentState(String line, boolean inComment) {
        int i = 0;
        int n = line.length();
        while (i < n) {
            if (inComment) {
                int end = line.indexOf("*/", i);
                if (end < 0) {
                    return true;
                }
                inComment = false;
                i = end + 2;
            } else {
                int lineComment = line.indexOf("//", i);
                int start = line.indexOf("/*", i);
                if (start < 0 || (lineComment >= 0 && lineComment < start)) {
                    return false;
                }
                inComment = true;
                i = start + 2;
            }
        }
        return inComment;
    }

    /** Splits a source into lines without the trailing empty segment. */
    static List<String> lines(String text) {
        List<String> out = new ArrayList<>(List.of(text.split("\n", -1)));
        if (!out.isEmpty() && out.get(out.size() - 1).isEmpty()) {
            out.remove(out.size() - 1);
        }
        return out;
    }
}
