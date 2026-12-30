package com.NiceMan9018.AetherionCore.aetherion_core.shader.glsl;

import java.util.LinkedHashSet;
import java.util.List;
import javax.annotation.Nullable;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Turns a pack's GLSL into something a core-profile context compiles (Phase 4b.3). Minecraft's
 * context is core, but most packs are written for the compatibility profile ({@code #version 120},
 * {@code #version 330 compatibility}). Works on tokens, line by line, outside comments:
 * <ul>
 *   <li>{@code #version} becomes {@code max(version, 330) core}, clamped to what the driver supports;</li>
 *   <li>{@code #extension} lines move up to just after it ({@code require} → {@code enable}); those
 *       whose features core 330 has are dropped. Their old lines stay as blanks, so line numbers hold;</li>
 *   <li>removed built-ins become {@code aetherion_*} declarations: matrices and fog as uniforms,
 *       {@code gl_Vertex}/{@code gl_Color}/{@code gl_Normal}/{@code gl_MultiTexCoordN} as vertex
 *       inputs, {@code gl_FrontColor}/{@code gl_TexCoord}/{@code gl_FogFragCoord} as varyings,
 *       {@code gl_FragData}/{@code gl_FragColor} as one output array;</li>
 *   <li>{@code texture2D}, {@code texture2DLod}, ... become {@code texture}, {@code textureLod}, ...;
 *       {@code shadow2D} and {@code ftransform} become helper functions;</li>
 *   <li>{@code attribute}/{@code varying} become {@code in}/{@code out};</li>
 *   <li>a variable called {@code texture} (the old atlas sampler name) becomes
 *       {@code aetherion_texture}, because in core it would hide the {@code texture()} function.</li>
 * </ul>
 * The header goes right after {@code #version}, before the assembler's first {@code #line}, so
 * compiler line numbers still point at the pack's files. Core-profile sources are left alone
 * apart from the version clamp. No GL: unit-testable.
 */
public final class GlslPatcher {
    /** {@code COMPUTE}: a pack's {@code .csh} (custom images); only the version and the common built-ins change. */
    public enum Stage { VERTEX, GEOMETRY, FRAGMENT, COMPUTE }

    /**
     * @param maxGlslVersion  highest {@code #version} the driver takes (e.g. 460; 410 on macOS)
     * @param fragmentOutputs the program's draw-target count; the {@code gl_FragData} replacement is
     *                        at least this big, and bigger if the source writes a higher index
     * @param defines         macros every program sees ({@code MC_VERSION}, ...), written after
     *                        {@code #version} since packs use them in code, not only in {@code #if}
     */
    public record Options(int maxGlslVersion, int fragmentOutputs, Map<String, String> defines,
                          @Nullable Geometry geometry) {
        public Options(int maxGlslVersion, int fragmentOutputs) {
            this(maxGlslVersion, fragmentOutputs, Map.of(), null);
        }

        public Options(int maxGlslVersion, int fragmentOutputs, Map<String, String> defines) {
            this(maxGlslVersion, fragmentOutputs, defines, null);
        }
    }

    /**
     * Geometry mode (Phase 4b.5): the program draws vanilla's vertices. {@code formatElements} are
     * the vertex format's attribute names in order ({@code Position}, {@code Color}, {@code UV0},
     * {@code UV1}, {@code UV2}, {@code Normal}); element i is attribute location i. The old built-ins
     * and the 1.17+ names become macros over those inputs and over uniforms the caller sets:
     * {@code aetherion_g_ModelView}, {@code aetherion_g_Projection}, {@code aetherion_g_ColorModulator},
     * and vanilla's own {@code ChunkOffset}. Other vertex inputs of the pack ({@code mc_Entity},
     * {@code at_tangent}, ...) get fixed locations from {@link #EXTRA_ATTRIBUTE_LOCATIONS} on, so they
     * never land on a format element's location.
     *
     * <p>{@code aetherionTerrain} (Phase 4b.5b): the vertices are Aetherion's extended terrain vertex
     * ({@code TerrainFormat}). Its attributes are declared at Aetherion's locations and decoded into
     * the same {@code aetherion_in_*} names (position from 1/256 block, light bytes to ivec2), and the
     * pack's own {@code mc_Entity} input becomes a macro over the vertex material (65535 → -1), so a
     * single vertex layout serves Aetherion's shader and the pack's.
     */
    public record Geometry(List<String> formatElements, boolean aetherionTerrain, @Nullable DhVertices dh) {
        public Geometry(List<String> formatElements) {
            this(formatElements, false, null);
        }

        /** A vertex Distant Horizons draws (IP.6). */
        public static Geometry forDistantHorizons(DhVertices vertices) {
            return new Geometry(List.of(), false, vertices);
        }

        /** Aetherion's extended terrain vertex. */
        public static Geometry forAetherionTerrain() {
            return new Geometry(List.of("Position", "Color", "UV0", "UV2", "Normal"), true, null);
        }
    }

    /**
     * What DH's vertex buffers hold (IP.6). {@code TERRAIN}: distant terrain, for {@code dh_terrain},
     * {@code dh_water} and {@code dh_shadow}. {@code GENERIC}: instanced boxes (clouds, beacon beams),
     * for {@code dh_generic}.
     */
    public enum DhVertices { TERRAIN, GENERIC }

    /** Locations of the pack-format vertex attributes in geometry mode (format elements use 0..7). */
    public static final Map<String, Integer> EXTRA_ATTRIBUTE_LOCATIONS = Map.of(
            "mc_Entity", 10, "mc_midTexCoord", 11, "at_tangent", 12, "at_midBlock", 13, "at_velocity", 14);
    private static final int FIRST_FREE_LOCATION = 15;
    /** Format element name → GLSL type. */
    private static final Map<String, String> ELEMENT_TYPES = Map.of("Position", "vec3", "Color", "vec4", "UV0", "vec2",
            "UV1", "ivec2", "UV2", "ivec2", "Normal", "vec3");
    private static final Map<String, String> MODERN_RENAMES = Map.ofEntries(
            Map.entry("vaPosition", "aetherion_m_vaPosition"), Map.entry("vaColor", "aetherion_m_vaColor"),
            Map.entry("vaUV0", "aetherion_m_vaUV0"), Map.entry("vaUV1", "aetherion_m_vaUV1"),
            Map.entry("vaUV2", "aetherion_m_vaUV2"), Map.entry("vaNormal", "aetherion_m_vaNormal"),
            Map.entry("modelViewMatrix", "aetherion_m_modelViewMatrix"),
            Map.entry("projectionMatrix", "aetherion_m_projectionMatrix"),
            Map.entry("normalMatrix", "aetherion_m_normalMatrix"), Map.entry("textureMatrix", "aetherion_m_textureMatrix"),
            Map.entry("chunkOffset", "aetherion_m_chunkOffset"));
    private static final Pattern MODERN_DECLARATION = Pattern.compile(
            "^\\s*(?:layout\\s*\\([^)]*\\)\\s*)?(?:uniform|in|attribute)\\s+(?:(?:highp|mediump|lowp)\\s+)?\\w+\\s+aetherion_m_\\w+\\s*;\\s*(//.*)?$");
    private static final Pattern INPUT_TYPE = Pattern.compile("^in\\s+(?:(?:highp|mediump|lowp)\\s+)?(\\w+)");
    private static final Pattern VERTEX_INPUT = Pattern.compile(
            "^(\\s*)(in\\s+(?:(?:highp|mediump|lowp)\\s+)?\\w+\\s+(\\w+)\\s*(?:\\[[^]]*\\])?\\s*;.*)$");

    /** {@code #line} source number of everything Aetherion adds, so errors there are not blamed on the pack. */
    public static final int HEADER_SOURCE = 9999;

    /** @param patched what was replaced, for logs and tests */
    public record Result(String source, int version, Set<String> patched) {
    }

    private static final Pattern VERSION = Pattern.compile("^\\s*#\\s*version\\s+(\\d+)\\s*(\\w+)?");
    private static final Pattern EXTENSION = Pattern.compile("^\\s*#\\s*extension\\s+(\\w+)\\s*:\\s*(\\w+)");
    private static final Pattern ALIAS = Pattern.compile("^\\s*#\\s*define\\s+(\\w+)\\s+(\\w+)\\s*(?://.*|/\\*.*)?$");
    private static final Pattern DIRECTIVE = Pattern.compile("^\\s*#\\s*(\\w+)");
    /** Extensions whose features core GLSL 3.30 has. */
    private static final Set<String> CORE_EXTENSIONS = Set.of("GL_EXT_gpu_shader4", "GL_ARB_shader_texture_lod",
            "GL_ARB_explicit_attrib_location", "GL_ARB_texture_rectangle", "GL_EXT_texture_array",
            "GL_ARB_draw_buffers", "GL_ARB_texture_gather_disabled");
    private static final int[] CORE_VERSIONS = {330, 400, 410, 420, 430, 440, 450, 460};

    private static final Map<String, String> FUNCTIONS = Map.ofEntries(
            Map.entry("texture1D", "texture"), Map.entry("texture2D", "texture"), Map.entry("texture3D", "texture"),
            Map.entry("textureCube", "texture"), Map.entry("texture2DRect", "texture"),
            Map.entry("texture1DLod", "textureLod"), Map.entry("texture2DLod", "textureLod"),
            Map.entry("texture3DLod", "textureLod"), Map.entry("textureCubeLod", "textureLod"),
            Map.entry("texture2DGrad", "textureGrad"), Map.entry("texture2DGradARB", "textureGrad"),
            Map.entry("texture3DGrad", "textureGrad"), Map.entry("texture2DLodARB", "textureLod"),
            Map.entry("texture2DProj", "textureProj"), Map.entry("texture2DProjLod", "textureProjLod"),
            Map.entry("texelFetch2D", "texelFetch"), Map.entry("texelFetch3D", "texelFetch"),
            Map.entry("textureSize2D", "textureSize"), Map.entry("texture2DArray", "texture"),
            Map.entry("shadow2D", "aetherion_shadow2D"), Map.entry("shadow2DLod", "aetherion_shadow2DLod"),
            Map.entry("ftransform", "aetherion_ftransform"));

    private static final Map<String, String> COMMON = Map.ofEntries(
            Map.entry("gl_ModelViewMatrix", "aetherion_ModelViewMatrix"),
            Map.entry("gl_ProjectionMatrix", "aetherion_ProjectionMatrix"),
            Map.entry("gl_ModelViewProjectionMatrix", "(aetherion_ProjectionMatrix * aetherion_ModelViewMatrix)"),
            Map.entry("gl_ModelViewMatrixInverse", "aetherion_ModelViewMatrixInverse"),
            Map.entry("gl_ProjectionMatrixInverse", "aetherion_ProjectionMatrixInverse"),
            Map.entry("gl_NormalMatrix", "aetherion_NormalMatrix"),
            Map.entry("gl_TextureMatrix", "aetherion_TextureMatrix"),
            Map.entry("gl_Fog", "aetherion_Fog"),
            Map.entry("gl_FogFragCoord", "aetherion_FogFragCoord"));

    private static final Map<String, String> VERTEX = Map.ofEntries(
            Map.entry("gl_Vertex", "aetherion_Vertex"),
            Map.entry("gl_Color", "aetherion_Color"),
            Map.entry("gl_Normal", "aetherion_Normal"),
            Map.entry("gl_MultiTexCoord0", "aetherion_MultiTexCoord0"),
            Map.entry("gl_MultiTexCoord1", "aetherion_MultiTexCoord1"),
            Map.entry("gl_MultiTexCoord2", "aetherion_MultiTexCoord2"),
            Map.entry("gl_FrontColor", "aetherion_FrontColor"),
            Map.entry("gl_BackColor", "aetherion_FrontColor"),
            Map.entry("gl_TexCoord", "aetherion_TexCoord"));

    private static final Map<String, String> FRAGMENT = Map.ofEntries(
            Map.entry("gl_Color", "aetherion_FrontColor"),
            Map.entry("gl_TexCoord", "aetherion_TexCoord"),
            Map.entry("gl_FragColor", "aetherion_FragData[0]"),
            Map.entry("gl_FragData", "aetherion_FragData"));

    /** Names of the 1.17+ vanilla-style inputs some compatibility packs use without declaring them. */
    private static final Map<String, String> MODERN_UNIFORMS = Map.of(
            "projectionMatrix", "mat4", "modelViewMatrix", "mat4", "normalMatrix", "mat3",
            "textureMatrix", "mat4", "chunkOffset", "vec3");
    private static final Map<String, String> MODERN_ATTRIBUTES = Map.of(
            "vaPosition", "vec3", "vaColor", "vec4", "vaUV0", "vec2", "vaUV1", "ivec2", "vaUV2", "ivec2",
            "vaNormal", "vec3");
    private static final Pattern FRAG_DATA_INDEX = Pattern.compile("gl_FragData\\s*\\[\\s*([^\\]]*)\\]");

    private GlslPatcher() {
    }

    public static Result patch(String source, Stage stage, Options options) {
        String[] lines = source.split("\n", -1);
        int versionLine = -1;
        int declared = 110;
        boolean core = false;
        boolean[] commented = {false};
        for (int i = 0; i < lines.length; i++) {
            boolean inside = commented[0];
            boolean onlyComment = onlyComment(lines[i], commented);
            Matcher m = VERSION.matcher(lines[i]);
            if (!inside && m.find()) {
                versionLine = i;
                declared = Integer.parseInt(m.group(1));
                core = "core".equals(m.group(2)) || (declared >= 140 && m.group(2) == null);
                break;
            }
            if (!onlyComment) {
                break; // #version must come first, after comments at most
            }
        }
        int version = outputVersion(declared, options.maxGlslVersion());
        Set<String> patched = new LinkedHashSet<>();
        if (versionLine >= 0 && version != declared || versionLine >= 0 && !core) {
            patched.add("#version " + declared + (core ? " core" : "") + " -> " + version + " core");
        }
        // Core-profile sources (and 140/150 without a profile, which are core) only need the version.
        boolean legacy = !core;

        StringBuilder extensions = new StringBuilder();
        StringBuilder body = new StringBuilder(source.length() + 256);
        Set<String> used = new LinkedHashSet<>();
        Set<String> identifiers = new java.util.HashSet<>();
        boolean[] inComment = {false};
        for (int i = 0; i < lines.length; i++) {
            if (i == versionLine) {
                continue;
            }
            String line = lines[i];
            if (!inComment[0]) {
                Matcher ext = EXTENSION.matcher(line);
                if (ext.find()) {
                    String name = ext.group(1);
                    if (!CORE_EXTENSIONS.contains(name)) {
                        extensions.append("#extension ").append(name).append(" : ")
                                .append(ext.group(2).equals("require") ? "enable" : ext.group(2)).append('\n');
                    }
                    patched.add("#extension " + name);
                    body.append('\n');
                    continue;
                }
                Matcher directive = DIRECTIVE.matcher(line);
                if (directive.find()) {
                    String keyword = directive.group(1);
                    if (keyword.equals("version") || keyword.equals("line") || keyword.equals("pragma")
                            || keyword.equals("ifdef") || keyword.equals("ifndef") || keyword.equals("undef")) {
                        body.append(line).append('\n');
                        continue;
                    }
                    // #define, #if, #elif: their bodies may use built-ins too.
                    String alias = legacy ? functionAlias(line, source, used, patched) : null;
                    if (alias != null) {
                        body.append(alias).append('\n');
                        continue;
                    }
                }
            }
            body.append(legacy ? patchLine(line, stage, declared, inComment, used, patched, identifiers) : line).append('\n');
        }
        body.setLength(Math.max(0, body.length() - 1));
        String bodyText = body.toString();
        if (options.geometry() != null) {
            bodyText = geometryBody(bodyText, stage, patched, options.geometry().aetherionTerrain());
        }
        Set<String> drawIdNames = new LinkedHashSet<>();
        boolean drawIds = options.geometry() != null && options.geometry().dh() == null;
        if (drawIds) {
            bodyText = drawIdUniforms(bodyText, patched, drawIdNames);
        }

        StringBuilder out = new StringBuilder(body.length() + 2048);
        out.append("#version ").append(version).append(" core\n");
        out.append(extensions);
        out.append("#line 1 ").append(HEADER_SOURCE).append('\n');
        for (Map.Entry<String, String> define : options.defines().entrySet()) {
            out.append("#define ").append(define.getKey());
            if (!define.getValue().isEmpty()) {
                out.append(' ').append(define.getValue());
            }
            out.append('\n');
        }
        if (legacy) {
            header(out, stage, used, options, fragDataSize(source, options.fragmentOutputs()));
            if (options.geometry() == null) {
                modernNames(out, stage, identifiers, source);
            }
        }
        if (options.geometry() != null) {
            for (String name : drawIdNames) {
                out.append(name.equals("entityColor") ? "vec4 " : "int ").append(name).append(";\n");
            }
            if (options.geometry().dh() != null) {
                dhHeader(out, stage, options.geometry().dh());
            } else {
                geometryHeader(out, stage, options.geometry(), bodyText);
            }
        }
        if (versionLine != 0) {
            // No #version, or comments before it: number the body from line 1 again. (After a
            // first-line #version, the assembler's own "#line 2 0" follows and does this.)
            out.append("#line 1 0\n");
        }
        out.append(bodyText);
        String text = out.toString();
        if (drawIds && (stage == Stage.VERTEX || !drawIdNames.isEmpty())) {
            text = wrapDrawIds(text, stage, drawIdNames);
        }
        return new Result(text, version, patched);
    }

    /** Whether the line holds nothing but comments and spaces; {@code inComment} is carried from line to line. */
    private static boolean onlyComment(String line, boolean[] inComment) {
        int i = 0;
        while (i < line.length()) {
            if (inComment[0]) {
                int end = line.indexOf("*/", i);
                if (end < 0) {
                    return true;
                }
                inComment[0] = false;
                i = end + 2;
            } else if (line.startsWith("//", i)) {
                return true;
            } else if (line.startsWith("/*", i)) {
                inComment[0] = true;
                i += 2;
            } else if (Character.isWhitespace(line.charAt(i))) {
                i++;
            } else {
                return false;
            }
        }
        return true;
    }

    /**
     * {@code #define FILTER texture} with {@code FILTER(...)} called somewhere: another name for the function
     * (Photon). Without brackets behind it, the word would be taken for the old sampler {@code texture}, and
     * {@code texture2D} would stay. Returns the line to write, or null when it is something else.
     */
    @javax.annotation.Nullable
    private static String functionAlias(String line, String source, Set<String> used, Set<String> patched) {
        Matcher alias = ALIAS.matcher(line);
        if (!alias.find()) {
            return null;
        }
        String function = alias.group(2);
        String mapped = function.equals("texture") ? function : FUNCTIONS.get(function);
        if (mapped == null || !Pattern.compile("\\b" + alias.group(1) + "\\s*\\(").matcher(source).find()) {
            return null;
        }
        if (!mapped.equals(function)) {
            used.add(function);
            patched.add(function);
        }
        return "#define " + alias.group(1) + " " + mapped;
    }

    // ---- per-vertex draw ids (Phase 7.3) -------------------------------------------------------

    /**
     * Vertex attribute of the draw ids: entity, block entity, item, entity colour (RGBA8, red in the
     * top byte). 9: vanilla's formats use 0–5, Aetherion's terrain 0–6 and 11–13, the pack's extra
     * inputs 10–14 and 15 on.
     */
    public static final int DRAW_IDS_LOCATION = 9;
    private static final Pattern DRAW_ID_UNIFORM = Pattern.compile(
            "^\\s*uniform\\s+(?:(?:highp|mediump|lowp)\\s+)?(int|vec4)\\s+(entityId|blockEntityId|currentRenderedItemId|entityColor)\\s*;\\s*(//.*)?$");

    /**
     * The pack's {@code entityId}, {@code blockEntityId}, {@code currentRenderedItemId} and
     * {@code entityColor} uniforms become plain globals of the same names, set from the per-vertex
     * draw ids before the pack's {@code main} runs ({@link #wrapDrawIds}), so one draw can hold many
     * entities, block entities and items (Phase 7.3). Globals, not macros: packs reuse these names
     * for locals ({@code int blockEntityId = mat;} in Complementary). The declaration lines are
     * emptied, keeping line numbers; {@code names} receives the names found.
     */
    static String drawIdUniforms(String body, Set<String> patched, Set<String> names) {
        if (!body.contains("entityId") && !body.contains("blockEntityId") && !body.contains("currentRenderedItemId")
                && !body.contains("entityColor")) {
            return body;
        }
        String[] lines = body.split("\n", -1);
        StringBuilder out = new StringBuilder(body.length());
        for (int i = 0; i < lines.length; i++) {
            Matcher m = DRAW_ID_UNIFORM.matcher(lines[i]);
            if (m.matches()) {
                names.add(m.group(2));
                patched.add("uniform " + m.group(2) + " -> per-vertex draw id");
                out.append("// ").append(m.group(2)).append(": per-vertex draw id (Aetherion)");
            } else {
                out.append(lines[i]);
            }
            if (i < lines.length - 1) {
                out.append('\n');
            }
        }
        return out.toString();
    }

    /**
     * Gbuffers programs: the pack's {@code main} becomes {@code aetherion_idsMain}, and a new
     * {@code main} sets the draw-id globals, from the attribute in the vertex stage (which also
     * forwards it to the fragment stage as a flat varying) or from that varying, then calls it.
     * A later {@link #injectClipDistance} or {@link #injectFlagOutput} renames this {@code main} in turn.
     */
    static String wrapDrawIds(String patched, Stage stage, Set<String> names) {
        StringBuilder out = new StringBuilder(patched.length() + 300);
        boolean[] inComment = {false};
        String[] lines = patched.split("\n", -1);
        for (int l = 0; l < lines.length; l++) {
            String line = lines[l];
            out.append(line.stripLeading().startsWith("#") ? line : renameMain(line, inComment, "aetherion_idsMain"));
            if (l < lines.length - 1) {
                out.append('\n');
            }
        }
        String ids = stage == Stage.VERTEX ? "aetherion_DrawIds" : "aetherion_drawIdsV";
        out.append("\n// ---- Aetherion draw ids ----\nvoid main() {\n");
        if (stage == Stage.VERTEX) {
            out.append("    aetherion_drawIdsV = aetherion_DrawIds;\n");
        }
        for (String name : names) {
            out.append("    ").append(name).append(" = ").append(switch (name) {
                case "entityId" -> ids + ".x";
                case "blockEntityId" -> ids + ".y";
                case "currentRenderedItemId" -> ids + ".z";
                default -> "vec4((" + ids + ".w >> 24) & 255, (" + ids + ".w >> 16) & 255, (" + ids + ".w >> 8) & 255, "
                        + ids + ".w & 255) * (1.0 / 255.0)";
            }).append(";\n");
        }
        out.append("    aetherion_idsMain();\n}\n");
        return out.toString();
    }

    static int outputVersion(int declared, int max) {
        int wanted = Math.max(declared, 330);
        int best = 330;
        for (int v : CORE_VERSIONS) {
            if (v <= wanted && v <= Math.max(max, 330)) {
                best = v;
            }
        }
        return best;
    }

    private static String patchLine(String line, Stage stage, int declared, boolean[] inComment, Set<String> used,
                                     Set<String> patched, Set<String> identifiers) {
        StringBuilder out = new StringBuilder(line.length() + 16);
        int n = line.length();
        int i = 0;
        while (i < n) {
            char c = line.charAt(i);
            if (inComment[0]) {
                int end = line.indexOf("*/", i);
                if (end < 0) {
                    out.append(line, i, n);
                    return out.toString();
                }
                out.append(line, i, end + 2);
                i = end + 2;
                inComment[0] = false;
            } else if (c == '/' && i + 1 < n && line.charAt(i + 1) == '/') {
                out.append(line, i, n);
                return out.toString();
            } else if (c == '/' && i + 1 < n && line.charAt(i + 1) == '*') {
                out.append("/*");
                i += 2;
                inComment[0] = true;
            } else if (Character.isLetter(c) || c == '_') {
                int start = i;
                while (i < n && (Character.isLetterOrDigit(line.charAt(i)) || line.charAt(i) == '_')) {
                    i++;
                }
                String word = line.substring(start, i);
                char next = nextNonSpace(line, i);
                out.append(replace(word, next, line, i, stage, declared, used, patched, identifiers));
                if (word.equals("varying") && stage == Stage.FRAGMENT && nextWord(line, i).equals("out")) {
                    // GL_EXT_gpu_shader4's "varying out vec4 x;" (a fragment output): drop "varying".
                    out.setLength(out.length() - "in".length());
                    i = skipSpaces(line, i);
                }
            } else if (Character.isDigit(c)) {
                int start = i;
                while (i < n && (Character.isLetterOrDigit(line.charAt(i)) || line.charAt(i) == '.')) {
                    i++;
                }
                out.append(line, start, i);
            } else {
                out.append(c);
                i++;
            }
        }
        return out.toString();
    }

    private static String replace(String word, char next, String line, int end, Stage stage, int declared,
                                  Set<String> used, Set<String> patched, Set<String> identifiers) {
        identifiers.add(word);
        String mapped = null;
        if (word.startsWith("gl_")) {
            Map<String, String> stageMap = stage == Stage.VERTEX ? VERTEX : stage == Stage.FRAGMENT ? FRAGMENT : Map.of();
            mapped = stageMap.get(word);
            if (mapped == null) {
                mapped = COMMON.get(word);
            }
            if (mapped != null) {
                used.add(word);
            }
        } else if (next == '(' && FUNCTIONS.containsKey(word)) {
            mapped = FUNCTIONS.get(word);
            used.add(word);
        } else if (word.equals("texture") && next != '(') {
            mapped = "aetherion_texture";
        } else if (word.equals("attribute")) {
            mapped = stage == Stage.VERTEX ? "in" : word;
        } else if (word.equals("varying")) {
            mapped = stage == Stage.VERTEX ? "out" : stage == Stage.FRAGMENT ? "in" : word;
        }
        if (mapped == null || mapped.equals(word)) {
            return word;
        }
        patched.add(word);
        return mapped;
    }

    private static char nextNonSpace(String line, int from) {
        int i = skipSpaces(line, from);
        return i < line.length() ? line.charAt(i) : '\n';
    }

    private static int skipSpaces(String line, int from) {
        int i = from;
        while (i < line.length() && (line.charAt(i) == ' ' || line.charAt(i) == '\t')) {
            i++;
        }
        return i;
    }

    private static String nextWord(String line, int from) {
        int i = skipSpaces(line, from);
        int start = i;
        while (i < line.length() && (Character.isLetterOrDigit(line.charAt(i)) || line.charAt(i) == '_')) {
            i++;
        }
        return line.substring(start, i);
    }

    /** Declarations for the built-ins the source used, in dependency order. */
    private static void header(StringBuilder out, Stage stage, Set<String> used, Options options, int fragData) {
        if (used.isEmpty()) {
            return;
        }
        out.append("// ---- Aetherion compatibility header (core profile replacements) ----\n");
        boolean fog = used.contains("gl_Fog");
        if (fog) {
            out.append("struct aetherion_FogParameters { vec4 color; float density; float start; float end; float scale; };\n");
            out.append("uniform aetherion_FogParameters aetherion_Fog;\n");
        }
        boolean ftransform = used.contains("ftransform");
        boolean modelView = ftransform || used.contains("gl_ModelViewMatrix") || used.contains("gl_ModelViewProjectionMatrix");
        boolean projection = ftransform || used.contains("gl_ProjectionMatrix") || used.contains("gl_ModelViewProjectionMatrix");
        boolean geometry = options.geometry() != null; // matrices and vertex inputs are macros then
        if (modelView && !geometry) {
            out.append("uniform mat4 aetherion_ModelViewMatrix;\n");
        }
        if (projection && !geometry) {
            out.append("uniform mat4 aetherion_ProjectionMatrix;\n");
        }
        if (!geometry) {
            uniform(out, used, "gl_ModelViewMatrixInverse", "mat4 aetherion_ModelViewMatrixInverse");
            uniform(out, used, "gl_ProjectionMatrixInverse", "mat4 aetherion_ProjectionMatrixInverse");
            uniform(out, used, "gl_NormalMatrix", "mat3 aetherion_NormalMatrix");
        }
        if (geometry && options.geometry().dh() != null) {
            // DH's light coordinates are texture coordinates already.
            decl(out, used, "gl_TextureMatrix",
                    "const mat4 aetherion_TextureMatrix[3] = mat4[3](mat4(1.0), mat4(1.0), mat4(1.0));");
        } else {
            uniform(out, used, "gl_TextureMatrix", "mat4 aetherion_TextureMatrix[3]");
        }
        switch (stage) {
            case VERTEX -> {
                if (!geometry) {
                    if (used.contains("gl_Vertex") || ftransform) {
                        out.append("in vec4 aetherion_Vertex;\n");
                    }
                    decl(out, used, "gl_Color", "in vec4 aetherion_Color;");
                    decl(out, used, "gl_Normal", "in vec3 aetherion_Normal;");
                    decl(out, used, "gl_MultiTexCoord0", "in vec4 aetherion_MultiTexCoord0;");
                    decl(out, used, "gl_MultiTexCoord1", "in vec4 aetherion_MultiTexCoord1;");
                    decl(out, used, "gl_MultiTexCoord2", "in vec4 aetherion_MultiTexCoord2;");
                }
                if (used.contains("gl_FrontColor") || used.contains("gl_BackColor")) {
                    out.append("out vec4 aetherion_FrontColor;\n");
                }
                decl(out, used, "gl_TexCoord", "out vec4 aetherion_TexCoord[8];");
                decl(out, used, "gl_FogFragCoord", "out float aetherion_FogFragCoord;");
                if (ftransform && !geometry) {
                    out.append("vec4 aetherion_ftransform() { return aetherion_ProjectionMatrix * aetherion_ModelViewMatrix * aetherion_Vertex; }\n");
                }
            }
            case FRAGMENT -> {
                decl(out, used, "gl_Color", "in vec4 aetherion_FrontColor;");
                decl(out, used, "gl_TexCoord", "in vec4 aetherion_TexCoord[8];");
                decl(out, used, "gl_FogFragCoord", "in float aetherion_FogFragCoord;");
                if (used.contains("gl_FragData") || used.contains("gl_FragColor")) {
                    out.append("layout(location = 0) out vec4 aetherion_FragData[")
                            .append(fragData).append("];\n");
                }
            }
            case GEOMETRY, COMPUTE -> {
            }
        }
        if (used.contains("shadow2D")) {
            out.append("vec4 aetherion_shadow2D(sampler2DShadow s, vec3 c) { return vec4(texture(s, c)); }\n");
            if (stage == Stage.FRAGMENT) { // a bias argument is fragment-only in core
                out.append("vec4 aetherion_shadow2D(sampler2DShadow s, vec3 c, float bias) { return vec4(texture(s, c, bias)); }\n");
            }
        }
        if (used.contains("shadow2DLod")) {
            out.append("vec4 aetherion_shadow2DLod(sampler2DShadow s, vec3 c, float lod) { return vec4(textureLod(s, c, lod)); }\n");
        }
        out.append("// ---- end of header ----\n");
    }

    /**
     * Size of the {@code gl_FragData} replacement: the draw-target count, or more if the source
     * writes a higher literal index (packs do, in branches whose DRAWBUFFERS lists fewer targets;
     * extra outputs without a draw buffer are discarded). 8 if an index is not a literal.
     */
    static int fragDataSize(String source, int drawTargets) {
        int size = Math.max(1, drawTargets);
        Matcher m = FRAG_DATA_INDEX.matcher(source);
        while (m.find()) {
            String index = m.group(1).strip();
            if (index.matches("\\d+")) {
                size = Math.max(size, Integer.parseInt(index) + 1);
            } else {
                size = Math.max(size, 8);
            }
        }
        return Math.min(size, 8);
    }

    /** Declares 1.17+ names ({@code projectionMatrix}, {@code vaPosition}, ...) used but not declared. */
    private static void modernNames(StringBuilder out, Stage stage, Set<String> identifiers, String source) {
        for (Map.Entry<String, String> entry : MODERN_UNIFORMS.entrySet()) {
            if (identifiers.contains(entry.getKey()) && !declares(source, entry.getKey())) {
                out.append("uniform ").append(entry.getValue()).append(' ').append(entry.getKey()).append(";\n");
            }
        }
        if (stage == Stage.VERTEX) {
            for (Map.Entry<String, String> entry : MODERN_ATTRIBUTES.entrySet()) {
                if (identifiers.contains(entry.getKey()) && !declares(source, entry.getKey())) {
                    out.append("in ").append(entry.getValue()).append(' ').append(entry.getKey()).append(";\n");
                }
            }
        }
    }

    private static boolean declares(String source, String name) {
        return Pattern.compile("\\b(?:uniform|in|attribute)\\s+(?:(?:highp|mediump|lowp|flat|smooth)\\s+)?\\w+\\s+"
                + name + "\\b").matcher(source).find();
    }

    private static void uniform(StringBuilder out, Set<String> used, String builtin, String declaration) {
        if (used.contains(builtin)) {
            out.append("uniform ").append(declaration).append(";\n");
        }
    }

    private static void decl(StringBuilder out, Set<String> used, String builtin, String declaration) {
        if (used.contains(builtin)) {
            out.append(declaration).append('\n');
        }
    }

    // ---- geometry mode (4b.5) -------------------------------------------------------------------

    /**
     * Renames the 1.17+ names to macro names, drops the pack's declarations of them, and gives every
     * remaining vertex input a fixed location. Line count is kept.
     */
    private static String geometryBody(String body, Stage stage, Set<String> patched, boolean aetherionTerrain) {
        String renamed = renameTokens(body, MODERN_RENAMES, patched);
        String[] lines = renamed.split("\n", -1);
        int nextFree = FIRST_FREE_LOCATION;
        StringBuilder out = new StringBuilder(renamed.length() + 256);
        for (int i = 0; i < lines.length; i++) {
            String line = lines[i];
            if (MODERN_DECLARATION.matcher(line).matches()) {
                line = "";
            } else if (stage == Stage.VERTEX) {
                Matcher m = VERTEX_INPUT.matcher(line);
                if (m.matches() && !line.contains("layout") && aetherionTerrain && m.group(3).equals("mc_Entity")) {
                    // Same line, so numbering holds; the declared type keeps the pack's swizzles valid.
                    Matcher type = INPUT_TYPE.matcher(m.group(2));
                    line = type.find() ? m.group(1) + "#define mc_Entity " + type.group(1) + "(aetherion_entity())" : line;
                } else if (m.matches() && !line.contains("layout")) {
                    Integer location = EXTRA_ATTRIBUTE_LOCATIONS.get(m.group(3));
                    line = m.group(1) + "layout(location = " + (location != null ? location : nextFree++) + ") " + m.group(2);
                }
            }
            out.append(line);
            if (i < lines.length - 1) {
                out.append('\n');
            }
        }
        return out.toString();
    }

    /** Whole-word renames outside comments. */
    static String renameTokens(String text, Map<String, String> renames, Set<String> patched) {
        StringBuilder out = new StringBuilder(text.length() + 64);
        int n = text.length();
        int i = 0;
        while (i < n) {
            char c = text.charAt(i);
            if (c == '/' && i + 1 < n && text.charAt(i + 1) == '/') {
                int end = text.indexOf('\n', i);
                end = end < 0 ? n : end;
                out.append(text, i, end);
                i = end;
            } else if (c == '/' && i + 1 < n && text.charAt(i + 1) == '*') {
                int end = text.indexOf("*/", i + 2);
                end = end < 0 ? n : end + 2;
                out.append(text, i, end);
                i = end;
            } else if (Character.isLetter(c) || c == '_') {
                int start = i;
                while (i < n && (Character.isLetterOrDigit(text.charAt(i)) || text.charAt(i) == '_')) {
                    i++;
                }
                String word = text.substring(start, i);
                String renamed = renames.get(word);
                if (renamed != null) {
                    patched.add(word);
                }
                out.append(renamed != null ? renamed : word);
            } else if (Character.isDigit(c)) {
                int start = i;
                while (i < n && (Character.isLetterOrDigit(text.charAt(i)) || text.charAt(i) == '.')) {
                    i++;
                }
                out.append(text, start, i);
            } else {
                out.append(c);
                i++;
            }
        }
        return out.toString();
    }

    /** Inputs of the vanilla format, the geometry uniforms, and the macros over them. */
    private static void geometryHeader(StringBuilder out, Stage stage, Geometry geometry, String body) {
        List<String> elements = geometry.formatElements();
        boolean position = elements.contains("Position");
        boolean color = elements.contains("Color");
        boolean uv0 = elements.contains("UV0");
        boolean uv1 = elements.contains("UV1");
        boolean uv2 = elements.contains("UV2");
        boolean normal = elements.contains("Normal");
        out.append("// ---- Aetherion geometry inputs ----\n");
        for (String element : elements) {
            out.append("#define AETHERION_FORMAT_").append(element.toUpperCase(java.util.Locale.ROOT)).append('\n');
        }
        if (stage == Stage.VERTEX && geometry.aetherionTerrain()) {
            out.append("layout(location = 0) in uvec3 aetherion_in_PositionRaw;\n");
            out.append("layout(location = 1) in uint aetherion_in_Material;\n");
            out.append("layout(location = 2) in vec4 aetherion_in_Color;\n");
            out.append("layout(location = 3) in vec2 aetherion_in_UV0;\n");
            out.append("layout(location = 4) in uvec2 aetherion_in_LightRaw;\n");
            out.append("layout(location = 5) in uint aetherion_in_Flags;\n");
            out.append("layout(location = 6) in vec3 aetherion_in_Normal;\n");
            out.append("#define aetherion_in_Position (vec3(aetherion_in_PositionRaw) * (1.0 / 256.0) - 32.0)\n");
            out.append("#define aetherion_in_UV2 ivec2(aetherion_in_LightRaw)\n");
            out.append("vec4 aetherion_entity() {\n    return vec4(aetherion_in_Material == 65535u ? -1.0 : float(aetherion_in_Material),"
                    + " float((aetherion_in_Flags >> 3u) & 1u), 0.0, 1.0);\n}\n"); // y: fluid (TerrainFormat.FLAG_FLUID)
        } else if (stage == Stage.VERTEX) {
            for (int i = 0; i < elements.size(); i++) {
                String type = ELEMENT_TYPES.get(elements.get(i));
                if (type != null) {
                    out.append("layout(location = ").append(i).append(") in ").append(type).append(" aetherion_in_")
                            .append(elements.get(i)).append(";\n");
                }
            }
        }
        // Phase 7.3: the draw ids (entity, block entity, item, entity colour), per vertex.
        if (stage == Stage.VERTEX) {
            out.append("layout(location = ").append(DRAW_IDS_LOCATION).append(") in ivec4 aetherion_DrawIds;\n")
                    .append("flat out ivec4 aetherion_drawIdsV;\n");
        } else {
            out.append("flat in ivec4 aetherion_drawIdsV;\n");
        }
        out.append("uniform mat4 aetherion_g_ModelView;\nuniform mat4 aetherion_g_Projection;\n");
        out.append("uniform vec4 aetherion_g_ColorModulator;\n");
        boolean chunkOffset = body.contains("aetherion_Vertex") || body.contains("aetherion_m_chunkOffset")
                || body.contains("aetherion_ftransform");
        if (chunkOffset) {
            out.append("uniform vec3 ChunkOffset;\n");
        }
        String offset = chunkOffset ? "ChunkOffset" : "vec3(0.0)";
        // Old built-ins.
        out.append("#define aetherion_ModelViewMatrix aetherion_g_ModelView\n");
        out.append("#define aetherion_ProjectionMatrix aetherion_g_Projection\n");
        out.append("#define aetherion_ModelViewMatrixInverse inverse(aetherion_g_ModelView)\n");
        out.append("#define aetherion_ProjectionMatrixInverse inverse(aetherion_g_Projection)\n");
        out.append("#define aetherion_NormalMatrix mat3(aetherion_g_ModelView)\n");
        if (stage == Stage.VERTEX) {
            out.append("#define aetherion_Vertex vec4(").append(position ? "aetherion_in_Position + " + offset : "vec3(0.0)")
                    .append(", 1.0)\n");
            out.append("#define aetherion_Color (").append(color ? "aetherion_in_Color * " : "")
                    .append("aetherion_g_ColorModulator)\n");
            out.append("#define aetherion_MultiTexCoord0 vec4(").append(uv0 ? "aetherion_in_UV0" : "vec2(0.0)")
                    .append(", 0.0, 1.0)\n");
            // aetherion_minLight (4b.6b): a floor for portal worlds a pack would light as darkness.
            if (uv2) {
                out.append("uniform ivec2 aetherion_minLight;\n");
            }
            String light = uv2 ? "vec2(max(aetherion_in_UV2, aetherion_minLight))" : "vec2(240.0)";
            out.append("#define aetherion_MultiTexCoord1 vec4(").append(light).append(", 0.0, 1.0)\n");
            out.append("#define aetherion_MultiTexCoord2 aetherion_MultiTexCoord1\n");
            out.append("#define aetherion_Normal ").append(normal ? "aetherion_in_Normal" : "vec3(0.0, 1.0, 0.0)").append('\n');
            out.append("vec4 aetherion_ftransform() { return aetherion_g_Projection * aetherion_g_ModelView * aetherion_Vertex; }\n");
            // 1.17+ names.
            out.append("#define aetherion_m_vaPosition ").append(position ? "aetherion_in_Position" : "vec3(0.0)").append('\n');
            out.append("#define aetherion_m_vaColor ").append(color ? "aetherion_in_Color" : "vec4(1.0)").append('\n');
            out.append("#define aetherion_m_vaUV0 ").append(uv0 ? "aetherion_in_UV0" : "vec2(0.0)").append('\n');
            out.append("#define aetherion_m_vaUV1 ").append(uv1 ? "aetherion_in_UV1" : "ivec2(0, 10)").append('\n');
            out.append("#define aetherion_m_vaUV2 ").append(uv2 ? "max(aetherion_in_UV2, aetherion_minLight)" : "ivec2(240)")
                    .append('\n');
            out.append("#define aetherion_m_vaNormal ").append(normal ? "aetherion_in_Normal" : "vec3(0.0, 1.0, 0.0)").append('\n');
        }
        out.append("#define aetherion_m_modelViewMatrix aetherion_g_ModelView\n");
        out.append("#define aetherion_m_projectionMatrix aetherion_g_Projection\n");
        out.append("#define aetherion_m_normalMatrix mat3(aetherion_g_ModelView)\n");
        out.append("#define aetherion_m_textureMatrix aetherion_TextureMatrix0\n");
        out.append("#define aetherion_m_chunkOffset ").append(offset).append('\n');
        if (body.contains("aetherion_m_textureMatrix")) {
            out.append("uniform mat4 aetherion_TextureMatrix0;\n");
        }
        out.append("// ---- end of geometry inputs ----\n");
    }

    // ---- Distant Horizons (IP.6) ----------------------------------------------------------------

    /**
     * DH's vertex inputs under the names the patched pack source uses. A pack sees positions relative
     * to the camera, light as 0 to 1 texture coordinates (block, sky), no texture coordinates, and the
     * block material in the global {@code dhMaterialId}.
     */
    private static void dhHeader(StringBuilder out, Stage stage, DhVertices vertices) {
        out.append("// ---- Aetherion Distant Horizons inputs ----\n");
        out.append("uniform mat4 aetherion_g_ModelView;\nuniform mat4 aetherion_g_Projection;\n");
        out.append("#define aetherion_ModelViewMatrix aetherion_g_ModelView\n");
        out.append("#define aetherion_ProjectionMatrix aetherion_g_Projection\n");
        out.append("#define aetherion_ModelViewMatrixInverse inverse(aetherion_g_ModelView)\n");
        out.append("#define aetherion_ProjectionMatrixInverse inverse(aetherion_g_Projection)\n");
        out.append("#define aetherion_NormalMatrix mat3(aetherion_g_ModelView)\n");
        if (stage == Stage.VERTEX) {
            out.append(vertices == DhVertices.TERRAIN ? DH_TERRAIN_INPUTS : DH_GENERIC_INPUTS);
            out.append("#define aetherion_Vertex vec4(aetherion_dh_position(), 1.0)\n");
            out.append("#define aetherion_Color aetherion_in_Color\n");
            out.append("#define aetherion_MultiTexCoord0 vec4(0.0, 0.0, 0.0, 1.0)\n");
            out.append("#define aetherion_MultiTexCoord1 vec4((aetherion_dh_light() + 0.5) / 16.0, 0.0, 1.0)\n");
            out.append("#define aetherion_MultiTexCoord2 aetherion_MultiTexCoord1\n");
            out.append("#define aetherion_Normal aetherion_dh_normal()\n");
            out.append("vec4 aetherion_ftransform() { return aetherion_g_Projection * aetherion_g_ModelView * aetherion_Vertex; }\n");
            out.append("#define aetherion_m_vaPosition aetherion_dh_position()\n");
            out.append("#define aetherion_m_vaColor aetherion_in_Color\n");
            out.append("#define aetherion_m_vaUV0 vec2(0.0)\n");
            out.append("#define aetherion_m_vaUV1 ivec2(0, 10)\n");
            out.append("#define aetherion_m_vaUV2 ivec2(aetherion_dh_light() * 16.0)\n");
            out.append("#define aetherion_m_vaNormal aetherion_dh_normal()\n");
        }
        out.append("#define aetherion_m_modelViewMatrix aetherion_g_ModelView\n");
        out.append("#define aetherion_m_projectionMatrix aetherion_g_Projection\n");
        out.append("#define aetherion_m_normalMatrix mat3(aetherion_g_ModelView)\n");
        out.append("#define aetherion_m_textureMatrix mat4(1.0)\n");
        out.append("#define aetherion_m_chunkOffset vec3(0.0)\n");
        out.append("// ---- end of Distant Horizons inputs ----\n");
    }

    /**
     * Position in blocks from the buffer's corner; w: sky light in bits 0-3, block light in 4-7, then
     * two bits each for x, y, z (set, negative) that nudge neighbouring faces apart. DH applies the
     * nudge to x and z only. Extra: material, normal index, texture tile.
     */
    private static final String DH_TERRAIN_INPUTS = """
            layout(location = 0) in uvec4 aetherion_in_Position;
            layout(location = 1) in vec4 aetherion_in_Color;
            layout(location = 2) in uvec4 aetherion_in_Extra;
            uniform vec3 aetherion_dh_ModelOffset;
            uniform float aetherion_dh_MicroOffset;
            int dhMaterialId = int(aetherion_in_Extra.x);
            float aetherion_dh_nudge(uint shift) {
                uint bits = (aetherion_in_Position.w >> shift) & 3u;
                return bits == 0u ? 0.0 : (bits & 2u) != 0u ? -aetherion_dh_MicroOffset : aetherion_dh_MicroOffset;
            }
            vec3 aetherion_dh_position() {
                return aetherion_dh_ModelOffset + vec3(aetherion_in_Position.xyz)
                        + vec3(aetherion_dh_nudge(8u), 0.0, aetherion_dh_nudge(12u));
            }
            vec2 aetherion_dh_light() {
                return vec2(float((aetherion_in_Position.w >> 4u) & 15u), float(aetherion_in_Position.w & 15u));
            }
            vec3 aetherion_dh_normal() {
                uint face = aetherion_in_Extra.y; // down, up, north, south, west, east
                float side = (face & 1u) == 0u ? -1.0 : 1.0;
                return face < 2u ? vec3(0.0, side, 0.0) : face < 4u ? vec3(0.0, 0.0, side) : vec3(side, 0.0, 0.0);
            }
            """;
    /** One box per instance, four vertices per face: north, south, west, east, down, up. */
    private static final String DH_GENERIC_INPUTS = """
            layout(location = 0) in vec3 aetherion_in_Position;
            layout(location = 1) in vec4 aetherion_in_Color;
            layout(location = 2) in vec3 aetherion_in_Scale;
            layout(location = 3) in ivec3 aetherion_in_Chunk;
            layout(location = 4) in vec3 aetherion_in_SubChunk;
            layout(location = 5) in int aetherion_in_Material;
            uniform ivec3 aetherion_dh_OffsetChunk;
            uniform vec3 aetherion_dh_OffsetSubChunk;
            uniform ivec3 aetherion_dh_CameraChunk;
            uniform vec3 aetherion_dh_CameraSubChunk;
            uniform int aetherion_dh_SkyLight;
            uniform int aetherion_dh_BlockLight;
            int dhMaterialId = aetherion_in_Material;
            vec3 aetherion_dh_position() {
                return aetherion_in_Position * aetherion_in_Scale
                        + vec3(aetherion_in_Chunk + aetherion_dh_OffsetChunk - aetherion_dh_CameraChunk) * 16.0
                        + aetherion_in_SubChunk + aetherion_dh_OffsetSubChunk - aetherion_dh_CameraSubChunk;
            }
            vec2 aetherion_dh_light() {
                return vec2(float(aetherion_dh_BlockLight), float(aetherion_dh_SkyLight));
            }
            vec3 aetherion_dh_normal() {
                int face = gl_VertexID / 4;
                float side = (face & 1) == 0 ? -1.0 : 1.0;
                return face < 2 ? vec3(0.0, 0.0, side) : face < 4 ? vec3(side, 0.0, 0.0) : vec3(0.0, side, 0.0);
            }
            """;

    // ---- clip plane (4b.6) -----------------------------------------------------------------------

    /**
     * Aetherion terrain mode, vertex stage: the pack's {@code main} is renamed, and a new {@code main}
     * calls it and then writes {@code gl_ClipDistance[0]} from the vertex's camera-relative position
     * and {@code aetherion_ClipPlane}. A portal world is cut at its exit plane this way. The default
     * plane (0, 0, 0, 1) keeps everything; the distance is ignored while {@code GL_CLIP_DISTANCE0} is off.
     */
    public static String injectClipDistance(String patchedVertex) {
        StringBuilder out = new StringBuilder(patchedVertex.length() + 320);
        boolean[] inComment = {false};
        String[] lines = patchedVertex.split("\n", -1);
        for (int l = 0; l < lines.length; l++) {
            String line = lines[l];
            out.append(line.stripLeading().startsWith("#") ? line : renameMain(line, inComment));
            if (l < lines.length - 1) {
                out.append('\n');
            }
        }
        out.append("\n// ---- Aetherion clip plane ----\n");
        if (!patchedVertex.contains("uniform vec3 ChunkOffset;")) {
            out.append("uniform vec3 ChunkOffset;\n");
        }
        out.append("uniform vec4 aetherion_ClipPlane;\n")
                .append("void main() {\n    aetherion_packMain();\n")
                .append("    gl_ClipDistance[0] = dot(vec4(aetherion_in_Position + ChunkOffset, 1.0), aetherion_ClipPlane);\n}\n");
        return out.toString();
    }

    // ---- dimension flag (wired in 4b.5/4b.6) ---------------------------------------------------

    /**
     * Makes a {@code gbuffers_*} fragment shader also write the dimension flag: the pack's
     * {@code main} is renamed and a new {@code main} calls it, then writes
     * {@code aetherion_dimensionValue} to an extra {@code uint} output at {@code location}.
     * {@code discard} in the pack's code still discards the flag write.
     */
    public static String injectFlagOutput(String patchedFragment, int location) {
        StringBuilder out = new StringBuilder(patchedFragment.length() + 256);
        boolean[] inComment = {false};
        String[] lines = patchedFragment.split("\n", -1);
        for (int l = 0; l < lines.length; l++) {
            String line = lines[l];
            out.append(line.stripLeading().startsWith("#") ? line : renameMain(line, inComment));
            if (l < lines.length - 1) {
                out.append('\n');
            }
        }
        out.append("\n// ---- Aetherion dimension flag ----\n")
                .append("layout(location = ").append(location).append(") out uint aetherion_flagOut;\n")
                .append("uniform uint aetherion_dimensionValue;\n")
                .append("void main() {\n    aetherion_packMain();\n    aetherion_flagOut = aetherion_dimensionValue;\n}\n");
        return out.toString();
    }

    // ---- alpha test (2026-12-18, the user's report: sign text boxes, black villager hoods) ----------

    /** Name of the uniform {@link #injectAlphaTest} compares against; below 0 = no test. */
    public static final String ALPHA_TEST_UNIFORM = "aetherion_alphaTest";
    private static final Pattern LOCATION_ZERO_OUTPUT = Pattern.compile(
            "layout\\s*\\(\\s*location\\s*=\\s*0\\s*\\)\\s*out\\s+(?:(?:highp|mediump|lowp)\\s+)?vec4\\s+(\\w+)\\s*(\\[)?");
    private static final Pattern LOCATION_ZERO_LINE = Pattern.compile(
            "layout\\s*\\(\\s*location\\s*=\\s*0\\s*\\)\\s*out\\s+(?:(?:highp|mediump|lowp)\\s+)?(\\w+)\\s+(\\w+)\\s*(\\[)?[^;\\n]*;");
    /** Stands for the output at location 0 of the branch that is compiled. */
    private static final String ALPHA_OUTPUT = "aetherion_alphaOutput";
    private static final Pattern OWN_TEST = Pattern.compile("\\b(?:discard|alphaTestRef)\\b");
    private static final Pattern ANY_OUTPUT = Pattern.compile(
            "(?m)^\\s*(?:layout\\s*\\([^)]*\\)\\s*)?out\\s+(?:(?:highp|mediump|lowp)\\s+)?(\\w+)\\s+(\\w+)\\s*(\\[)?");

    /**
     * The expression for what a patched fragment shader writes at location 0, or null when it cannot
     * be told: {@code aetherion_FragData[0]} (packs writing {@code gl_FragData}/{@code gl_FragColor}),
     * the pack's own {@code layout(location = 0) out vec4}, or its only {@code vec4} output.
     */
    @Nullable
    static String locationZeroOutput(String patchedFragment) {
        if (patchedFragment.contains("out vec4 aetherion_FragData[")) {
            return "aetherion_FragData[0]";
        }
        Matcher zero = LOCATION_ZERO_OUTPUT.matcher(patchedFragment);
        if (zero.find()) {
            return zero.group(1) + (zero.group(2) != null ? "[0]" : "");
        }
        Matcher any = ANY_OUTPUT.matcher(patchedFragment);
        String only = null;
        int count = 0;
        while (any.find()) {
            count++;
            if (any.group(1).equals("vec4")) {
                only = any.group(2) + (any.group(3) != null ? "[0]" : "");
            }
        }
        return count == 1 ? only : null;
    }

    /**
     * Vanilla's alpha test for a pack's geometry program. Vanilla's own core shaders discard
     * transparent texels ({@code rendertype_text}, the entity cutout shaders: {@code a < 0.1};
     * {@code cutout_mipped}: {@code a < 0.5}); many packs leave that to the loader and write every
     * texel of a glyph quad or hat layer as an opaque G-buffer pixel. The pack's {@code main} is
     * renamed and a new {@code main} calls it, then discards when location 0's alpha is below
     * {@value #ALPHA_TEST_UNIFORM}, which the draw sets from the vanilla shader it replaces (below 0:
     * no test). Returns the source unchanged when location 0 cannot be found, and for a program that names its
     * own outputs and discards itself: what it writes there need not be a colour. Photon packs the light level
     * into that alpha, so everything without sky light was thrown away (flames, mobs in caves; 2026-12-29).
     */
    public static String injectAlphaTest(String patchedFragment) {
        String output = locationZeroOutput(patchedFragment);
        boolean legacy = output != null && output.startsWith("aetherion_FragData");
        if (output == null || !legacy && OWN_TEST.matcher(patchedFragment).find()) {
            return patchedFragment;
        }
        // Several outputs at location 0 sit in different #if branches (Photon): each names itself in its
        // branch, and only one with an alpha can be tested.
        boolean branches = !legacy && LOCATION_ZERO_LINE.matcher(patchedFragment).results().count() > 1;
        if (branches) {
            output = ALPHA_OUTPUT;
            patchedFragment = LOCATION_ZERO_LINE.matcher(patchedFragment).replaceAll(m -> Matcher.quoteReplacement(
                    m.group(1).equals("vec4") ? m.group() + "\n#define " + ALPHA_OUTPUT + " " + m.group(2) + (m.group(3) != null ? "[0]" : "") + "\n"
                            : m.group()));
        }
        StringBuilder out = new StringBuilder(patchedFragment.length() + 256);
        boolean[] inComment = {false};
        String[] lines = patchedFragment.split("\n", -1);
        for (int l = 0; l < lines.length; l++) {
            String line = lines[l];
            out.append(line.stripLeading().startsWith("#") ? line : renameMain(line, inComment, "aetherion_alphaMain"));
            if (l < lines.length - 1) {
                out.append('\n');
            }
        }
        out.append("\n// ---- Aetherion alpha test ----\n")
                .append("uniform float ").append(ALPHA_TEST_UNIFORM).append(";\n")
                .append("void main() {\n    aetherion_alphaMain();\n")
                .append(branches ? "#ifdef " + ALPHA_OUTPUT + "\n" : "")
                .append("    if (").append(output).append(".a < ").append(ALPHA_TEST_UNIFORM).append(") discard;\n")
                .append(branches ? "#endif\n" : "").append("}\n");
        return out.toString();
    }

    private static String renameMain(String line, boolean[] inComment) {
        return renameMain(line, inComment, "aetherion_packMain");
    }

    private static String renameMain(String line, boolean[] inComment, String renamed) {
        StringBuilder out = new StringBuilder(line.length() + 16);
        int i = 0;
        int n = line.length();
        while (i < n) {
            char c = line.charAt(i);
            if (inComment[0]) {
                int end = line.indexOf("*/", i);
                if (end < 0) {
                    out.append(line, i, n);
                    return out.toString();
                }
                out.append(line, i, end + 2);
                i = end + 2;
                inComment[0] = false;
            } else if (c == '/' && i + 1 < n && line.charAt(i + 1) == '/') {
                out.append(line, i, n);
                return out.toString();
            } else if (c == '/' && i + 1 < n && line.charAt(i + 1) == '*') {
                out.append("/*");
                i += 2;
                inComment[0] = true;
            } else if (Character.isLetter(c) || c == '_') {
                int start = i;
                while (i < n && (Character.isLetterOrDigit(line.charAt(i)) || line.charAt(i) == '_')) {
                    i++;
                }
                String word = line.substring(start, i);
                out.append(word.equals("main") ? renamed : word);
            } else {
                out.append(c);
                i++;
            }
        }
        return out.toString();
    }
}
