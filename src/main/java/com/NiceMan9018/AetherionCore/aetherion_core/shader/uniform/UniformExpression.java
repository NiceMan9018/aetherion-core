package com.NiceMan9018.AetherionCore.aetherion_core.shader.uniform;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Parses the expressions of {@code uniform.<type>.<name>} and {@code variable.<type>.<name>} lines
 * in {@code shaders.properties} (Phase 4b.4) into a tree evaluated every frame.
 * <p>
 * Values are {@code double[]}: length 1 for scalars and booleans (0/1), 2–4 for vectors, 16 for a
 * column-major {@code mat4}. Supported, following the pack format's documented expression language:
 * <ul>
 *   <li>operators {@code + - * / %} (component-wise, scalars broadcast), {@code == != < > <= >=},
 *       {@code && || !}, parentheses;</li>
 *   <li>component access {@code v.x}/{@code .rgba}/{@code .xy} and matrix elements {@code m.col.row};</li>
 *   <li>functions: {@code sin cos tan asin acos atan atan2 torad todeg exp log pow sqrt abs signum
 *       floor ceil frac round min max clamp fmod random}, {@code if(c, a[, c2, b, ...], else)},
 *       {@code between(x, min, max)}, {@code equals(a, b, epsilon)}, {@code in(x, a, b, ...)},
 *       {@code smooth([id,] value[, fadeUp[, fadeDown]])} (seconds), {@code vec2/vec3/vec4(...)};</li>
 *   <li>constants {@code pi true false}, and whatever the {@link Resolver} knows (uniforms, other
 *       custom variables, {@code BIOME_*}).</li>
 * </ul>
 * No GL, no Minecraft: unit-testable.
 */
public final class UniformExpression {
    /** Per-frame input: seconds since the last frame (for {@code smooth}). */
    public interface Frame {
        double frameTime();
    }

    public interface Node {
        int size();

        double[] eval(Frame frame);
    }

    /** Names in expressions: returns null when unknown. */
    public interface Resolver {
        Node resolve(String name);
    }

    public static final class ParseException extends Exception {
        public ParseException(String message) {
            super(message);
        }
    }

    private final String text;
    private final Resolver resolver;
    private final List<String> tokens = new ArrayList<>();
    private int pos;

    private UniformExpression(String text, Resolver resolver) {
        this.text = text;
        this.resolver = resolver;
    }

    public static Node parse(String text, Resolver resolver) throws ParseException {
        UniformExpression parser = new UniformExpression(text.strip().replaceAll(";\\s*$", ""), resolver);
        parser.tokenize();
        if (parser.tokens.isEmpty()) {
            throw new ParseException("empty expression");
        }
        Node node = parser.or();
        if (parser.pos < parser.tokens.size()) {
            throw new ParseException("unexpected '" + parser.tokens.get(parser.pos) + "'");
        }
        return node;
    }

    /** Identifiers an expression mentions (for ordering custom variables). */
    public static List<String> identifiers(String text) {
        List<String> out = new ArrayList<>();
        UniformExpression e = new UniformExpression(text, name -> null);
        e.tokenize();
        for (int i = 0; i < e.tokens.size(); i++) {
            String t = e.tokens.get(i);
            boolean member = i > 0 && e.tokens.get(i - 1).equals(".");
            if (!member && (Character.isLetter(t.charAt(0)) || t.charAt(0) == '_')) {
                out.add(t);
            }
        }
        return out;
    }

    // ---- tokens --------------------------------------------------------------------------------

    private void tokenize() {
        int n = text.length();
        int i = 0;
        while (i < n) {
            char c = text.charAt(i);
            if (Character.isWhitespace(c)) {
                i++;
            } else if (Character.isDigit(c) || c == '.' && i + 1 < n && Character.isDigit(text.charAt(i + 1))
                    && !(i > 0 && (Character.isLetterOrDigit(text.charAt(i - 1)) || text.charAt(i - 1) == ')'))) {
                int start = i;
                while (i < n && (Character.isDigit(text.charAt(i)) || text.charAt(i) == '.')) {
                    i++;
                }
                if (i < n && (text.charAt(i) == 'e' || text.charAt(i) == 'E') && i + 1 < n
                        && (Character.isDigit(text.charAt(i + 1)) || text.charAt(i + 1) == '-' || text.charAt(i + 1) == '+')) {
                    i += 2;
                    while (i < n && Character.isDigit(text.charAt(i))) {
                        i++;
                    }
                }
                tokens.add(text.substring(start, i));
                if (i < n && (text.charAt(i) == 'f' || text.charAt(i) == 'F')) {
                    i++;
                }
            } else if (Character.isLetter(c) || c == '_') {
                int start = i;
                while (i < n && (Character.isLetterOrDigit(text.charAt(i)) || text.charAt(i) == '_')) {
                    i++;
                }
                tokens.add(text.substring(start, i));
            } else if (i + 1 < n && List.of("==", "!=", "<=", ">=", "&&", "||").contains(text.substring(i, i + 2))) {
                tokens.add(text.substring(i, i + 2));
                i += 2;
            } else {
                tokens.add(String.valueOf(c));
                i++;
            }
        }
    }

    private String peek() {
        return pos < tokens.size() ? tokens.get(pos) : "";
    }

    private boolean accept(String token) {
        if (peek().equals(token)) {
            pos++;
            return true;
        }
        return false;
    }

    private void expect(String token) throws ParseException {
        if (!accept(token)) {
            throw new ParseException("expected '" + token + "' but found '" + peek() + "'");
        }
    }

    // ---- grammar -------------------------------------------------------------------------------

    private Node or() throws ParseException {
        Node left = and();
        while (accept("||")) {
            Node a = left;
            Node b = and();
            left = scalar(f -> truth(a.eval(f)) || truth(b.eval(f)) ? 1 : 0);
        }
        return left;
    }

    private Node and() throws ParseException {
        Node left = equality();
        while (accept("&&")) {
            Node a = left;
            Node b = equality();
            left = scalar(f -> truth(a.eval(f)) && truth(b.eval(f)) ? 1 : 0);
        }
        return left;
    }

    private Node equality() throws ParseException {
        Node left = comparison();
        while (true) {
            if (accept("==")) {
                Node a = left;
                Node b = comparison();
                left = scalar(f -> a.eval(f)[0] == b.eval(f)[0] ? 1 : 0);
            } else if (accept("!=")) {
                Node a = left;
                Node b = comparison();
                left = scalar(f -> a.eval(f)[0] != b.eval(f)[0] ? 1 : 0);
            } else {
                return left;
            }
        }
    }

    private Node comparison() throws ParseException {
        Node left = additive();
        while (true) {
            String op = peek();
            if (!op.equals("<") && !op.equals(">") && !op.equals("<=") && !op.equals(">=")) {
                return left;
            }
            pos++;
            Node a = left;
            Node b = additive();
            left = switch (op) {
                case "<" -> scalar(f -> a.eval(f)[0] < b.eval(f)[0] ? 1 : 0);
                case ">" -> scalar(f -> a.eval(f)[0] > b.eval(f)[0] ? 1 : 0);
                case "<=" -> scalar(f -> a.eval(f)[0] <= b.eval(f)[0] ? 1 : 0);
                default -> scalar(f -> a.eval(f)[0] >= b.eval(f)[0] ? 1 : 0);
            };
        }
    }

    private Node additive() throws ParseException {
        Node left = multiplicative();
        while (true) {
            if (accept("+")) {
                left = binary(left, multiplicative(), Double::sum);
            } else if (accept("-")) {
                left = binary(left, multiplicative(), (x, y) -> x - y);
            } else {
                return left;
            }
        }
    }

    private Node multiplicative() throws ParseException {
        Node left = unary();
        while (true) {
            if (accept("*")) {
                left = binary(left, unary(), (x, y) -> x * y);
            } else if (accept("/")) {
                left = binary(left, unary(), (x, y) -> x / y);
            } else if (accept("%")) {
                left = binary(left, unary(), (x, y) -> x % y);
            } else {
                return left;
            }
        }
    }

    private Node unary() throws ParseException {
        if (accept("-")) {
            Node a = unary();
            return map(a, x -> -x);
        }
        if (accept("+")) {
            return unary();
        }
        if (accept("!")) {
            Node a = unary();
            return scalar(f -> truth(a.eval(f)) ? 0 : 1);
        }
        return postfix(primary());
    }

    private Node postfix(Node node) throws ParseException {
        while (accept(".")) {
            String member = peek();
            pos++;
            if (member.isEmpty()) {
                throw new ParseException("expected a component after '.'");
            }
            if (Character.isDigit(member.charAt(0))) {
                // m.col.row: "2.0" is one number token; "2" then ".0" is two.
                String[] parts = member.split("\\.");
                int col = Integer.parseInt(parts[0]);
                int row;
                if (parts.length > 1 && !parts[1].isEmpty()) {
                    row = Integer.parseInt(parts[1]);
                } else {
                    expect(".");
                    row = Integer.parseInt(peek());
                    pos++;
                }
                if (node.size() != 16 || col > 3 || row > 3) {
                    throw new ParseException("matrix element ." + col + "." + row + " of a non-matrix");
                }
                int index = col * 4 + row;
                Node m = node;
                node = scalar(f -> m.eval(f)[index]);
            } else {
                int[] indices = new int[member.length()];
                for (int i = 0; i < member.length(); i++) {
                    indices[i] = switch (member.charAt(i)) {
                        case 'x', 'r', 's' -> 0;
                        case 'y', 'g', 't' -> 1;
                        case 'z', 'b', 'p' -> 2;
                        case 'w', 'a', 'q' -> 3;
                        default -> throw new ParseException("unknown component ." + member);
                    };
                    if (indices[i] >= node.size()) {
                        throw new ParseException("component ." + member + " out of range");
                    }
                }
                Node v = node;
                node = new Fixed(indices.length, f -> {
                    double[] in = v.eval(f);
                    double[] out = new double[indices.length];
                    for (int i = 0; i < indices.length; i++) {
                        out[i] = in[indices[i]];
                    }
                    return out;
                });
            }
        }
        return node;
    }

    private Node primary() throws ParseException {
        String token = peek();
        if (token.isEmpty()) {
            throw new ParseException("unexpected end");
        }
        pos++;
        if (token.equals("(")) {
            Node inner = or();
            expect(")");
            return inner;
        }
        char c = token.charAt(0);
        if (Character.isDigit(c) || c == '.') {
            try {
                return constant(Double.parseDouble(token));
            } catch (NumberFormatException e) {
                throw new ParseException("bad number '" + token + "'");
            }
        }
        if (!Character.isLetter(c) && c != '_') {
            throw new ParseException("unexpected '" + token + "'");
        }
        if (accept("(")) {
            List<Node> args = new ArrayList<>();
            if (!accept(")")) {
                do {
                    args.add(or());
                } while (accept(","));
                expect(")");
            }
            return function(token, args);
        }
        switch (token) {
            case "pi":
                return constant(Math.PI);
            case "true":
                return constant(1);
            case "false":
                return constant(0);
            default:
                break;
        }
        Node resolved = resolver.resolve(token);
        if (resolved == null) {
            throw new ParseException("unknown name '" + token + "'");
        }
        return resolved;
    }

    private Node function(String name, List<Node> args) throws ParseException {
        String lower = name.toLowerCase(Locale.ROOT);
        switch (lower) {
            case "sin": return unaryFunction(name, args, Math::sin);
            case "cos": return unaryFunction(name, args, Math::cos);
            case "tan": return unaryFunction(name, args, Math::tan);
            case "asin": return unaryFunction(name, args, Math::asin);
            case "acos": return unaryFunction(name, args, Math::acos);
            case "atan": return unaryFunction(name, args, Math::atan);
            case "torad": return unaryFunction(name, args, Math::toRadians);
            case "todeg": return unaryFunction(name, args, Math::toDegrees);
            case "exp": return unaryFunction(name, args, Math::exp);
            case "log": return unaryFunction(name, args, Math::log);
            case "sqrt": return unaryFunction(name, args, Math::sqrt);
            case "abs": return unaryFunction(name, args, Math::abs);
            case "signum": return unaryFunction(name, args, Math::signum);
            case "floor": return unaryFunction(name, args, Math::floor);
            case "ceil": return unaryFunction(name, args, Math::ceil);
            case "round": return unaryFunction(name, args, x -> (double) Math.round(x));
            case "frac": return unaryFunction(name, args, x -> x - Math.floor(x));
            case "atan2": {
                arity(name, args, 2, 2);
                return binary(args.get(0), args.get(1), Math::atan2);
            }
            case "pow": {
                arity(name, args, 2, 2);
                return binary(args.get(0), args.get(1), Math::pow);
            }
            case "fmod": {
                arity(name, args, 2, 2);
                return binary(args.get(0), args.get(1), (x, y) -> x - y * Math.floor(x / y));
            }
            case "min":
            case "max": {
                arity(name, args, 1, Integer.MAX_VALUE);
                boolean max = lower.equals("max");
                Node result = args.get(0);
                for (int i = 1; i < args.size(); i++) {
                    result = binary(result, args.get(i), max ? Math::max : Math::min);
                }
                return result;
            }
            case "clamp": {
                arity(name, args, 3, 3);
                return binary(binary(args.get(0), args.get(1), Math::max), args.get(2), Math::min);
            }
            case "random": {
                arity(name, args, 0, 0);
                return scalar(f -> Math.random());
            }
            case "if": return ifFunction(args);
            case "between": {
                arity(name, args, 3, 3);
                Node x = args.get(0), lo = args.get(1), hi = args.get(2);
                return scalar(f -> {
                    double v = x.eval(f)[0];
                    return v >= lo.eval(f)[0] && v <= hi.eval(f)[0] ? 1 : 0;
                });
            }
            case "equals": {
                arity(name, args, 3, 3);
                Node a = args.get(0), b = args.get(1), eps = args.get(2);
                return scalar(f -> Math.abs(a.eval(f)[0] - b.eval(f)[0]) <= eps.eval(f)[0] ? 1 : 0);
            }
            case "in": {
                arity(name, args, 2, Integer.MAX_VALUE);
                List<Node> options = List.copyOf(args.subList(1, args.size()));
                Node x = args.get(0);
                return scalar(f -> {
                    double v = x.eval(f)[0];
                    for (Node option : options) {
                        if (option.eval(f)[0] == v) {
                            return 1;
                        }
                    }
                    return 0;
                });
            }
            case "smooth": return smooth(args);
            case "vec2": return vector(name, args, 2);
            case "vec3": return vector(name, args, 3);
            case "vec4": return vector(name, args, 4);
            default:
                throw new ParseException("unknown function '" + name + "'");
        }
    }

    private static void arity(String name, List<Node> args, int min, int max) throws ParseException {
        if (args.size() < min || args.size() > max) {
            throw new ParseException(name + "() takes " + (min == max ? min : min + ".." + (max == Integer.MAX_VALUE ? "n" : max))
                    + " arguments, got " + args.size());
        }
    }

    private static Node unaryFunction(String name, List<Node> args, java.util.function.DoubleUnaryOperator op)
            throws ParseException {
        arity(name, args, 1, 1);
        return map(args.get(0), op);
    }

    /** {@code if(c1, v1, c2, v2, ..., else)}; values must share a size. */
    private static Node ifFunction(List<Node> args) throws ParseException {
        if (args.size() < 3 || args.size() % 2 == 0) {
            throw new ParseException("if() takes condition/value pairs and an else value");
        }
        int size = args.get(1).size();
        for (int i = 1; i < args.size(); i += 2) {
            if (args.get(i).size() != size) {
                throw new ParseException("if() branches differ in size");
            }
        }
        if (args.get(args.size() - 1).size() != size) {
            throw new ParseException("if() branches differ in size");
        }
        List<Node> list = List.copyOf(args);
        return new Fixed(size, f -> {
            for (int i = 0; i + 1 < list.size(); i += 2) {
                if (truth(list.get(i).eval(f))) {
                    return list.get(i + 1).eval(f);
                }
            }
            return list.get(list.size() - 1).eval(f);
        });
    }

    /**
     * {@code smooth(value)}, {@code smooth(value, fade)}, {@code smooth(value, fadeUp, fadeDown)},
     * {@code smooth(id, value, fadeUp, fadeDown)}. The state belongs to the call site, so the id
     * is not needed. Fade times are seconds to get within 1 % of a new value.
     */
    private static Node smooth(List<Node> args) throws ParseException {
        arity("smooth", args, 1, 4);
        Node value = args.size() == 4 ? args.get(1) : args.get(0);
        Node up = args.size() == 4 ? args.get(2) : args.size() >= 2 ? args.get(1) : constant(1);
        Node down = args.size() == 4 ? args.get(3) : args.size() == 3 ? args.get(2) : up;
        if (value.size() != 1) {
            throw new ParseException("smooth() takes a scalar");
        }
        return new Smooth(value, up, down);
    }

    /** Exponential approach: within 1 % of the target after {@code fade} seconds. */
    public static double approach(double current, double target, double dt, double fadeSeconds) {
        if (fadeSeconds <= 0.0) {
            return target;
        }
        if (dt <= 0.0) {
            return current;
        }
        double k = 1.0 - Math.pow(0.01, dt / fadeSeconds);
        return current + (target - current) * k;
    }

    private static final class Smooth implements Node {
        private final Node value;
        private final Node up;
        private final Node down;
        private double state;
        private boolean started;

        Smooth(Node value, Node up, Node down) {
            this.value = value;
            this.up = up;
            this.down = down;
        }

        @Override
        public int size() {
            return 1;
        }

        @Override
        public double[] eval(Frame frame) {
            double target = value.eval(frame)[0];
            if (!started) {
                state = target;
                started = true;
            } else {
                double fade = target > state ? up.eval(frame)[0] : down.eval(frame)[0];
                state = approach(state, target, frame.frameTime(), fade);
            }
            return new double[]{state};
        }
    }

    private static Node vector(String name, List<Node> args, int size) throws ParseException {
        int total = 0;
        for (Node arg : args) {
            total += arg.size();
        }
        if (args.size() == 1 && args.get(0).size() == 1) {
            Node a = args.get(0);
            return new Fixed(size, f -> {
                double[] out = new double[size];
                java.util.Arrays.fill(out, a.eval(f)[0]);
                return out;
            });
        }
        if (total != size) {
            throw new ParseException(name + "() needs " + size + " components, got " + total);
        }
        List<Node> list = List.copyOf(args);
        return new Fixed(size, f -> {
            double[] out = new double[size];
            int i = 0;
            for (Node arg : list) {
                for (double v : arg.eval(f)) {
                    out[i++] = v;
                }
            }
            return out;
        });
    }

    // ---- node helpers --------------------------------------------------------------------------

    private record Fixed(int size, java.util.function.Function<Frame, double[]> body) implements Node {
        @Override
        public double[] eval(Frame frame) {
            return body.apply(frame);
        }
    }

    public static Node constant(double value) {
        double[] v = {value};
        return new Fixed(1, f -> v);
    }

    private static Node scalar(java.util.function.ToDoubleFunction<Frame> body) {
        return new Fixed(1, f -> new double[]{body.applyAsDouble(f)});
    }

    private static Node map(Node a, java.util.function.DoubleUnaryOperator op) {
        return new Fixed(a.size(), f -> {
            double[] in = a.eval(f);
            double[] out = new double[in.length];
            for (int i = 0; i < in.length; i++) {
                out[i] = op.applyAsDouble(in[i]);
            }
            return out;
        });
    }

    private static Node binary(Node a, Node b, java.util.function.DoubleBinaryOperator op) throws ParseException {
        if (a.size() != b.size() && a.size() != 1 && b.size() != 1) {
            throw new ParseException("size mismatch: " + a.size() + " and " + b.size() + " components");
        }
        int size = Math.max(a.size(), b.size());
        return new Fixed(size, f -> {
            double[] x = a.eval(f);
            double[] y = b.eval(f);
            double[] out = new double[size];
            for (int i = 0; i < size; i++) {
                out[i] = op.applyAsDouble(x[x.length == 1 ? 0 : i], y[y.length == 1 ? 0 : i]);
            }
            return out;
        });
    }

    static boolean truth(double[] value) {
        return value[0] != 0.0;
    }
}
