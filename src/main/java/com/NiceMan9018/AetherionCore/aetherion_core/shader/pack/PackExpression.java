package com.NiceMan9018.AetherionCore.aetherion_core.shader.pack;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;
import javax.annotation.Nullable;

/**
 * Evaluates the integer/float expressions of {@code #if} lines and of {@code program.*.enabled}
 * properties: numbers, identifiers, {@code defined X}, unary {@code ! - + ~}, the C binary
 * operators and {@code ?:}. An identifier is looked up through the resolver; one it does not know
 * is 0, as in C. True is 1.
 */
public final class PackExpression {
    /** Thrown for malformed expressions; the caller decides whether that is fatal. */
    public static final class ParseException extends RuntimeException {
        public ParseException(String message) {
            super(message);
        }
    }

    /** What an identifier means: its value, and whether it is defined at all. */
    public interface Resolver {
        boolean isDefined(String name);

        /** Value of a defined identifier as expression text (may itself contain identifiers); null = 0. */
        @Nullable
        String valueOf(String name);
    }

    private static final int MAX_EXPANSION_DEPTH = 32;

    private final List<String> tokens;
    private int pos;

    private PackExpression(List<String> tokens) {
        this.tokens = tokens;
    }

    public static double evaluate(String expression, Resolver resolver) {
        List<String> tokens = expand(tokenize(expression), resolver, 0);
        PackExpression parser = new PackExpression(tokens);
        double value = parser.ternaryTop();
        if (parser.pos != tokens.size()) {
            throw new ParseException("Unexpected '" + tokens.get(parser.pos) + "' in: " + expression);
        }
        return value;
    }

    public static boolean isTrue(String expression, Resolver resolver) {
        return evaluate(expression, resolver) != 0.0;
    }

    /** A resolver over plain object-like macros (name → value text, "" for an empty define). */
    public static Resolver ofMacros(Function<String, String> lookup) {
        return new Resolver() {
            @Override
            public boolean isDefined(String name) {
                return lookup.apply(name) != null;
            }

            @Override
            public String valueOf(String name) {
                String value = lookup.apply(name);
                return value == null || value.isBlank() ? "1" : value;
            }
        };
    }

    // ---- tokens --------------------------------------------------------------------------------

    static List<String> tokenize(String text) {
        List<String> out = new ArrayList<>();
        int i = 0;
        int n = text.length();
        while (i < n) {
            char c = text.charAt(i);
            if (Character.isWhitespace(c)) {
                i++;
            } else if (Character.isLetter(c) || c == '_') {
                int start = i;
                while (i < n && (Character.isLetterOrDigit(text.charAt(i)) || text.charAt(i) == '_')) {
                    i++;
                }
                out.add(text.substring(start, i));
            } else if (Character.isDigit(c) || (c == '.' && i + 1 < n && Character.isDigit(text.charAt(i + 1)))) {
                int start = i;
                if (c == '0' && i + 1 < n && (text.charAt(i + 1) == 'x' || text.charAt(i + 1) == 'X')) {
                    i += 2;
                    while (i < n && Character.digit(text.charAt(i), 16) >= 0) {
                        i++;
                    }
                } else {
                    while (i < n && (Character.isDigit(text.charAt(i)) || text.charAt(i) == '.')) {
                        i++;
                    }
                    if (i < n && (text.charAt(i) == 'e' || text.charAt(i) == 'E')) {
                        i++;
                        if (i < n && (text.charAt(i) == '+' || text.charAt(i) == '-')) {
                            i++;
                        }
                        while (i < n && Character.isDigit(text.charAt(i))) {
                            i++;
                        }
                    }
                }
                String number = text.substring(start, i);
                while (i < n && "uUfFlL".indexOf(text.charAt(i)) >= 0) {
                    i++; // literal suffixes
                }
                out.add(number);
            } else if (c == '/' && i + 1 < n && text.charAt(i + 1) == '/') {
                break; // line comment
            } else if (c == '/' && i + 1 < n && text.charAt(i + 1) == '*') {
                int end = text.indexOf("*/", i + 2);
                i = end < 0 ? n : end + 2;
            } else {
                String two = i + 1 < n ? text.substring(i, i + 2) : "";
                if (two.equals("&&") || two.equals("||") || two.equals("==") || two.equals("!=")
                        || two.equals("<=") || two.equals(">=") || two.equals("<<") || two.equals(">>")) {
                    out.add(two);
                    i += 2;
                } else {
                    out.add(String.valueOf(c));
                    i++;
                }
            }
        }
        return out;
    }

    /** Replaces {@code defined X} by 0/1 and macros by their (recursively expanded) values. */
    private static List<String> expand(List<String> tokens, Resolver resolver, int depth) {
        if (depth > MAX_EXPANSION_DEPTH) {
            throw new ParseException("Macro expansion too deep");
        }
        List<String> out = new ArrayList<>(tokens.size());
        for (int i = 0; i < tokens.size(); i++) {
            String token = tokens.get(i);
            if (token.equals("defined")) {
                boolean paren = i + 1 < tokens.size() && tokens.get(i + 1).equals("(");
                int nameIndex = paren ? i + 2 : i + 1;
                if (nameIndex >= tokens.size() || !isIdentifier(tokens.get(nameIndex))) {
                    throw new ParseException("'defined' without a name");
                }
                out.add(resolver.isDefined(tokens.get(nameIndex)) ? "1" : "0");
                i = nameIndex;
                if (paren) {
                    if (i + 1 >= tokens.size() || !tokens.get(i + 1).equals(")")) {
                        throw new ParseException("'defined(' without ')'");
                    }
                    i++;
                }
            } else if (isIdentifier(token)) {
                if (i + 1 < tokens.size() && tokens.get(i + 1).equals("(")) {
                    // Function-like macro call: not expanded; counts as 0 like any unknown name.
                    int depthParen = 0;
                    int j = i + 1;
                    for (; j < tokens.size(); j++) {
                        if (tokens.get(j).equals("(")) {
                            depthParen++;
                        } else if (tokens.get(j).equals(")") && --depthParen == 0) {
                            break;
                        }
                    }
                    out.add("0");
                    i = j;
                } else if (token.equals("true")) {
                    out.add("1");
                } else if (token.equals("false")) {
                    out.add("0");
                } else if (resolver.isDefined(token)) {
                    String value = resolver.valueOf(token);
                    if (value == null || value.isBlank()) {
                        out.add("0");
                    } else {
                        List<String> inner = tokenize(value);
                        if (inner.size() == 1 && inner.get(0).equals(token)) {
                            out.add("0"); // #define X X
                        } else {
                            out.add("(");
                            out.addAll(expand(inner, resolver, depth + 1));
                            out.add(")");
                        }
                    }
                } else {
                    out.add("0");
                }
            } else {
                out.add(token);
            }
        }
        return out;
    }

    private static boolean isIdentifier(String token) {
        char c = token.charAt(0);
        return Character.isLetter(c) || c == '_';
    }

    // ---- recursive descent, lowest precedence first -------------------------------------------

    /** A value and whether it came from a floating-point literal (for '/' semantics). */
    private record Value(double v, boolean isFloat) {
        static Value of(double v) {
            return new Value(v, false);
        }

        static Value bool(boolean b) {
            return new Value(b ? 1 : 0, false);
        }
    }

    private double ternaryTop() {
        return ternary().v;
    }

    private Value ternary() {
        Value condition = binary(0);
        if (peek("?")) {
            pos++;
            Value a = ternary();
            expect(":");
            Value b = ternary();
            return condition.v != 0.0 ? a : b;
        }
        return condition;
    }

    private static final String[][] LEVELS = {
            {"||"}, {"&&"}, {"|"}, {"^"}, {"&"}, {"==", "!="}, {"<", ">", "<=", ">="}, {"<<", ">>"},
            {"+", "-"}, {"*", "/", "%"},
    };

    private Value binary(int level) {
        if (level == LEVELS.length) {
            return unary();
        }
        Value left = binary(level + 1);
        while (pos < tokens.size()) {
            String op = tokens.get(pos);
            if (!contains(LEVELS[level], op)) {
                break;
            }
            pos++;
            Value right = binary(level + 1);
            left = apply(op, left, right);
        }
        return left;
    }

    private static boolean contains(String[] ops, String op) {
        for (String candidate : ops) {
            if (candidate.equals(op)) {
                return true;
            }
        }
        return false;
    }

    private static Value apply(String op, Value left, Value right) {
        double a = left.v;
        double b = right.v;
        boolean isFloat = left.isFloat || right.isFloat;
        return switch (op) {
            case "||" -> Value.bool(a != 0 || b != 0);
            case "&&" -> Value.bool(a != 0 && b != 0);
            case "|" -> Value.of((long) a | (long) b);
            case "^" -> Value.of((long) a ^ (long) b);
            case "&" -> Value.of((long) a & (long) b);
            case "==" -> Value.bool(a == b);
            case "!=" -> Value.bool(a != b);
            case "<" -> Value.bool(a < b);
            case ">" -> Value.bool(a > b);
            case "<=" -> Value.bool(a <= b);
            case ">=" -> Value.bool(a >= b);
            case "<<" -> Value.of((long) a << (long) b);
            case ">>" -> Value.of((long) a >> (long) b);
            case "+" -> new Value(a + b, isFloat);
            case "-" -> new Value(a - b, isFloat);
            case "*" -> new Value(a * b, isFloat);
            case "/" -> {
                if (b == 0) {
                    throw new ParseException("Division by zero");
                }
                yield isFloat ? new Value(a / b, true) : Value.of((long) a / (long) b);
            }
            case "%" -> {
                if (b == 0) {
                    throw new ParseException("Division by zero");
                }
                yield Value.of((long) a % (long) b);
            }
            default -> throw new ParseException("Unknown operator " + op);
        };
    }

    private Value unary() {
        if (pos >= tokens.size()) {
            throw new ParseException("Expression ends early");
        }
        String token = tokens.get(pos);
        switch (token) {
            case "!" -> {
                pos++;
                return Value.bool(unary().v == 0.0);
            }
            case "-" -> {
                pos++;
                Value inner = unary();
                return new Value(-inner.v, inner.isFloat);
            }
            case "+" -> {
                pos++;
                return unary();
            }
            case "~" -> {
                pos++;
                return Value.of(~(long) unary().v);
            }
            case "(" -> {
                pos++;
                Value value = ternary();
                expect(")");
                return value;
            }
            default -> {
                pos++;
                return number(token);
            }
        }
    }

    private static Value number(String token) {
        try {
            if (token.startsWith("0x") || token.startsWith("0X")) {
                return Value.of(Long.parseLong(token.substring(2), 16));
            }
            boolean isFloat = token.indexOf('.') >= 0 || token.indexOf('e') >= 0 || token.indexOf('E') >= 0;
            return new Value(Double.parseDouble(token), isFloat);
        } catch (NumberFormatException e) {
            throw new ParseException("Not a number: '" + token + "'");
        }
    }

    private boolean peek(String token) {
        return pos < tokens.size() && tokens.get(pos).equals(token);
    }

    private void expect(String token) {
        if (!peek(token)) {
            throw new ParseException("Expected '" + token + "'");
        }
        pos++;
    }
}
