package com.NiceMan9018.AetherionCore.aetherion_core.shader.pack;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class PreprocessorTest {
    private static double eval(String expression, Map<String, String> macros) {
        GlslPreprocessor preprocessor = new GlslPreprocessor(macros, w -> {
        });
        return PackExpression.evaluate(expression, preprocessor.resolver());
    }

    @Test
    void evaluatesCExpressions() {
        assertEquals(7, eval("1 + 2 * 3", Map.of()));
        assertEquals(9, eval("(1 + 2) * 3", Map.of()));
        assertEquals(1, eval("MC_VERSION >= 11600 && !defined NOPE", Map.of("MC_VERSION", "12101")));
        assertEquals(1, eval("defined(A) || B", Map.of("A", "")));
        assertEquals(0, eval("UNKNOWN", Map.of()));
        assertEquals(255, eval("0xFF", Map.of()));
        assertEquals(2, eval("5 / 2", Map.of()));
        assertEquals(2.5, eval("5.0 / 2", Map.of()));
        assertEquals(3, eval("A ? 3 : 4", Map.of("A", "B + 1", "B", "0")));
        assertEquals(1, eval("1.0f < 2u", Map.of()));
        assertEquals(0, eval("FN(3) > 1", Map.of()), "function-like macro calls count as 0");
        assertThrows(PackExpression.ParseException.class, () -> eval("1 +", Map.of()));
        assertThrows(PackExpression.ParseException.class, () -> eval("1 / 0", Map.of()));
    }

    @Test
    void keepsActiveBranchesAndLineCount() {
        String source = String.join("\n",
                "#version 330",
                "#define A 2",
                "#if A == 1",
                "one",
                "#elif A == 2",
                "two",
                "#ifdef B",
                "nested",
                "#endif",
                "#else",
                "other",
                "#endif",
                "/* comment",
                "#define C",
                "*/",
                "#ifndef C",
                "noC",
                "#endif",
                "end");
        GlslPreprocessor preprocessor = new GlslPreprocessor(Map.of(), w -> {
        });
        String out = preprocessor.process(source);
        assertEquals(source.split("\n", -1).length, out.split("\n", -1).length);
        List<String> kept = out.lines().filter(l -> !l.isBlank()).toList();
        // "#define C" sits inside a block comment: text, not a directive.
        assertEquals(List.of("#version 330", "two", "/* comment", "#define C", "*/", "noC", "end"), kept);
        assertEquals("2", preprocessor.macros().get("A"));
        assertNull(preprocessor.macros().get("C"));
    }

    @Test
    void joinsContinuationsAndStripsDefineComments() {
        GlslPreprocessor preprocessor = new GlslPreprocessor(Map.of(), w -> {
        });
        preprocessor.process("#define LONG 1 + \\\n 2 // two\n#define F(x) x\n");
        assertEquals("1 +   2", preprocessor.macros().get("LONG"));
        assertTrue(preprocessor.macros().containsKey("F"));
        assertNull(preprocessor.macros().get("F"));
    }

    @Test
    void reportsUnbalancedConditionals() {
        List<String> warnings = new ArrayList<>();
        new GlslPreprocessor(Map.of(), warnings::add).process("#if 1\n#else\n#else\n#endif\n#endif\n#if 1\n");
        assertEquals(3, warnings.size(), warnings::toString);
    }

    @Test
    void normalizesPaths() {
        assertEquals("lib/x.glsl", ShaderPackSource.normalize("/lib/./sub/../x.glsl"));
        assertEquals("x.glsl", ShaderPackSource.normalize("lib\\..\\x.glsl"));
        assertNull(ShaderPackSource.normalize("../outside.glsl"));
        assertEquals("lib", ShaderPackSource.parent("lib/x.glsl"));
        assertEquals("", ShaderPackSource.parent("x.glsl"));
    }

    @Test
    void readsTargetNames() {
        assertEquals(0, ProgramDirectives.targetIndex("gcolor"));
        assertEquals(7, ProgramDirectives.targetIndex("gaux4"));
        assertEquals(15, ProgramDirectives.targetIndex("colortex15"));
        assertEquals(-1, ProgramDirectives.targetIndex("colortex16"));
        assertEquals(-1, ProgramDirectives.targetIndex("depthtex0"));
    }

    @Test
    void expandsMacrosInPropertiesLines() {
        GlslPreprocessor preprocessor = new GlslPreprocessor(Map.of("RES", "0.5", "A", "B", "B", "A", "D", "2"), w -> {
        }).expandingText();
        String out = preprocessor.process(String.join("\n",
                "size.buffer.colortex1 = RES RES",
                "#define LOCAL RES",
                "x = LOCAL",
                "loop = A",
                "keep = 2D 1e5 D_X \"RES\" // RES",
                "#if 0",
                "dead = RES",
                "#endif"));
        List<String> lines = out.lines().toList();
        assertEquals("size.buffer.colortex1 = 0.5 0.5", lines.get(0));
        assertEquals("x = 0.5", lines.get(2), "defines from the file itself are replaced too");
        assertEquals("loop = A", lines.get(3), "a macro is not replaced inside its own replacement");
        assertEquals("keep = 2D 1e5 D_X \"RES\" // RES", lines.get(4), "numbers, longer names, strings, comments");
        assertEquals("", lines.get(6));

        String program = new GlslPreprocessor(Map.of("RES", "0.5"), w -> {
        }).process("float r = RES;");
        assertEquals("float r = RES;", program, "program sources are not expanded");
    }

    @Test
    void shadersPropertiesAreReadAsIrisReadsThem() {
        Map<String, String> macros = Map.of("REFLECTION_RES", "0.5", "COLORED_LIGHTING", "", "SHADOW_QUALITY", "2");
        PackProperties properties = PackProperties.parse(String.join("\n",
                "size.buffer.colortex1 = REFLECTION_RES REFLECTION_RES",
                "program.world0/deferred1.enabled = COLORED_LIGHTING && SHADOW_QUALITY > 1",
                "#if COLORED_LIGHTING",
                "shadow.enabled = true",
                "#endif",
                "screen = SHADOW_QUALITY COLORED_LIGHTING [MORE]",
                "screen.MORE = REFLECTION_RES",
                "sliders = SHADOW_QUALITY REFLECTION_RES",
                "profile.LOW = !COLORED_LIGHTING SHADOW_QUALITY=1",
                "iris.features.optional = SSBO"), macros, w -> {
        });
        assertEquals("0.5 0.5", properties.get("size.buffer.colortex1"));
        assertEquals("1 && 2 > 1", properties.get("program.world0/deferred1.enabled"),
                "options without a value count as 1, as in Iris");
        assertEquals("true", properties.get("shadow.enabled"));
        assertEquals("SHADOW_QUALITY COLORED_LIGHTING [MORE]", properties.get("screen"));
        assertEquals("REFLECTION_RES", properties.get("screen.MORE"));
        assertEquals("SHADOW_QUALITY REFLECTION_RES", properties.get("sliders"));
        assertEquals("!COLORED_LIGHTING SHADOW_QUALITY=1", properties.get("profile.LOW"));
        assertEquals(List.of("MORE"), properties.order("screen."));
    }
}
