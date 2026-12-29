package com.NiceMan9018.AetherionCore.aetherion_core.nativepack;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

class ShaderTextTest {
    private static final PackFiles FILES = PackFiles.of(Map.of(
            "main.frag", "#include \"lib/b.glsl\"\n#include \"lib/a.glsl\"\nvoid main() { }\n",
            "lib/a.glsl", "float a;",
            "lib/b.glsl", "// b\n#include \"lib/a.glsl\" // for a\nfloat b;",
            "broken.frag", "\n#include \"lib/c.glsl\"\n"));

    @Test
    void filesAreIncludedOnceAndKeepTheirLines() {
        ShaderText.Assembled stage = new ShaderText(FILES, Map.of("QUALITY", "2")).file("main.frag");
        assertEquals(List.of("(generated)", "main.frag", "lib/b.glsl", "lib/a.glsl"), stage.files());
        assertEquals("""
                #version 330 core
                #define AETHERION 1
                #define QUALITY 2
                #line 1 1
                #line 1 2
                // b
                #line 1 3
                float a;
                #line 3 2
                float b;
                #line 2 1

                void main() { }

                """, stage.text());
    }

    @Test
    void compilerMessagesNameTheFile() {
        ShaderText.Assembled stage = new ShaderText(FILES, Map.of()).file("main.frag");
        assertEquals("lib/a.glsl:1 : error C0000: syntax error", stage.readable("3(1) : error C0000: syntax error")); // NVIDIA
        assertEquals("lib/b.glsl:3: 'x' : undeclared\nmain.frag:4: more",
                stage.readable("ERROR: 2:3: 'x' : undeclared\nERROR: 1:4: more")); // AMD
        assertEquals("nothing with a place", stage.readable("nothing with a place"));
    }

    @Test
    void aMissingFileIsNamedWithTheLineThatAsksForIt() {
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class, () -> new ShaderText(FILES, Map.of()).file("broken.frag"));
        assertEquals("broken.frag:2: there is no file lib/c.glsl", e.getMessage());
    }

    /** The block's size as GLSL's std140 rules give it for the declaration, against what is uploaded. */
    @Test
    void theFrameBlockIsLaidOutAsDeclared() {
        Map<String, int[]> types = Map.of("mat4", new int[] {64, 16}, "vec4", new int[] {16, 16}, "vec3", new int[] {12, 16},
                "ivec3", new int[] {12, 16}, "vec2", new int[] {8, 8}, "float", new int[] {4, 4}, "int", new int[] {4, 4});
        String glsl = FrameBlock.glsl();
        Matcher member = Pattern.compile("(?m)^ {4}(\\w+) \\w+(?:\\[(\\d+)])?;$").matcher(glsl);
        int offset = 0;
        int members = 0;
        while (member.find()) {
            int[] type = types.get(member.group(1));
            int count = member.group(2) == null ? 1 : Integer.parseInt(member.group(2));
            offset = (offset + type[1] - 1) / type[1] * type[1] + type[0] * count;
            members++;
        }
        assertEquals(glsl.lines().count() - 2, members);
        assertTrue(members > 40);
        assertEquals((offset + 15) / 16 * 16, FrameBlock.bytes());
    }
}
