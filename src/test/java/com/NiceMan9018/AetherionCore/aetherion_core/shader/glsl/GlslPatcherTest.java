package com.NiceMan9018.AetherionCore.aetherion_core.shader.glsl;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class GlslPatcherTest {
    private static final GlslPatcher.Options OPTIONS = new GlslPatcher.Options(460, 2);

    private static String patch(String source, GlslPatcher.Stage stage) {
        return GlslPatcher.patch(source, stage, OPTIONS).source();
    }

    /** The code after the header, without the header's own lines. */
    private static String body(String patched) {
        int end = patched.indexOf("// ---- end of header ----\n");
        return end < 0 ? patched.substring(patched.indexOf('\n') + 1)
                : patched.substring(end + "// ---- end of header ----\n".length());
    }

    @Test
    void upgradesLegacyVertexShader() {
        String source = """
                #version 120
                #line 2 0
                attribute vec4 mc_Entity;
                varying vec2 texcoord;
                varying vec4 color;
                void main() {
                    gl_Position = ftransform();
                    texcoord = (gl_TextureMatrix[0] * gl_MultiTexCoord0).xy;
                    color = gl_Color;
                    gl_FogFragCoord = length((gl_ModelViewMatrix * gl_Vertex).xyz);
                    vec3 n = gl_NormalMatrix * gl_Normal;
                }""";
        String out = patch(source, GlslPatcher.Stage.VERTEX);
        assertTrue(out.startsWith("#version 330 core\n"), out);
        assertTrue(out.contains("in vec4 aetherion_Vertex;"), out);
        assertTrue(out.contains("uniform mat4 aetherion_TextureMatrix[3];"), out);
        assertTrue(out.contains("in vec3 aetherion_Normal;"), out);
        assertTrue(out.contains("out float aetherion_FogFragCoord;"), out);
        assertTrue(out.contains("vec4 aetherion_ftransform()"), out);
        String body = body(out);
        assertTrue(body.startsWith("#line 2 0\nin vec4 mc_Entity;\nout vec2 texcoord;\nout vec4 color;\n"), body);
        assertTrue(body.contains("gl_Position = aetherion_ftransform();"), body);
        assertTrue(body.contains("(aetherion_TextureMatrix[0] * aetherion_MultiTexCoord0).xy"), body);
        assertTrue(body.contains("color = aetherion_Color;"), body);
        assertFalse(body.contains("gl_Vertex") || body.contains("gl_Normal") || body.contains("gl_Color"), body);
    }

    /** BSL 10 starts every program with a comment block. */
    @Test
    void versionMayFollowComments() {
        String out = patch("/* \nBSL Shaders\n#version 999\nhttps://example.com \n*/ // more\n\n#version 120 \n#line 8 0\nvarying vec2 uv;\n"
                + "void main() { uv = gl_Vertex.xy; }", GlslPatcher.Stage.VERTEX);
        assertTrue(out.startsWith("#version 330 core\n"), out);
        assertFalse(out.contains("#version 120"), out);
        assertTrue(out.contains("out vec2 uv;"), out);
        String none = patch("/* a */ varying vec2 uv;\n#version 150 core\n", GlslPatcher.Stage.VERTEX);
        assertTrue(none.contains("out vec2 uv;"), "code before it: not the version line any more: " + none);
    }

    /** Photon: {@code #define BLOOM_UPSAMPLING_FILTER texture // [texture bicubic_filter]}. */
    @Test
    void defineMayRenameATextureFunction() {
        String out = patch("#version 400 compatibility\nuniform sampler2D colortex0;\nin vec2 uv;\n#define FILTER texture // [texture other]\n"
                + "#define OLD texture2D\nvoid main() { gl_FragData[0] = FILTER(colortex0, uv) + OLD (colortex0, uv); }", GlslPatcher.Stage.FRAGMENT);
        assertTrue(out.contains("#define FILTER texture\n"), out);
        assertTrue(out.contains("#define OLD texture\n"), out);
        assertFalse(out.contains("aetherion_texture"), out);
        String sampler = patch("#version 120\nuniform sampler2D texture;\n#define ALBEDO texture\nvarying vec2 uv;\n"
                + "void main() { gl_FragColor = texture2D(ALBEDO, uv); }", GlslPatcher.Stage.FRAGMENT);
        assertTrue(sampler.contains("#define ALBEDO aetherion_texture"), sampler);
    }

    @Test
    void upgradesLegacyFragmentShader() {
        String source = """
                #version 120
                #extension GL_EXT_gpu_shader4 : enable
                #extension GL_ARB_shader_texture_lod : require
                #extension GL_ARB_gpu_shader5 : require
                uniform sampler2D texture;
                uniform sampler2DShadow shadow;
                varying vec2 texcoord;
                void main() {
                    vec4 c = texture2D(texture, texcoord) * gl_Color;
                    c.rgb *= shadow2D(shadow, vec3(texcoord, 0.5)).r;
                    c += texture2DLod(texture, texcoord, 2.0);
                /* DRAWBUFFERS:01 */
                    gl_FragData[0] = c; // gl_FragColor in a comment stays
                    gl_FragData[1] = vec4(gl_FogFragCoord);
                }""";
        GlslPatcher.Result result = GlslPatcher.patch(source, GlslPatcher.Stage.FRAGMENT, OPTIONS);
        String out = result.source();
        assertTrue(out.startsWith("#version 330 core\n#extension GL_ARB_gpu_shader5 : enable\n"), out);
        assertFalse(out.contains("GL_EXT_gpu_shader4"), out);
        assertTrue(out.contains("layout(location = 0) out vec4 aetherion_FragData[2];"), out);
        assertTrue(out.contains("in vec4 aetherion_FrontColor;"), out);
        assertTrue(out.contains("vec4 aetherion_shadow2D(sampler2DShadow s, vec3 c)"), out);
        String body = body(out);
        assertTrue(body.contains("uniform sampler2D aetherion_texture;"), body);
        assertTrue(body.contains("in vec2 texcoord;"), body);
        assertTrue(body.contains("texture(aetherion_texture, texcoord) * aetherion_FrontColor"), body);
        assertTrue(body.contains("aetherion_shadow2D(shadow, vec3(texcoord, 0.5)).r"), body);
        assertTrue(body.contains("textureLod(aetherion_texture, texcoord, 2.0)"), body);
        assertTrue(body.contains("aetherion_FragData[0] = c; // gl_FragColor in a comment stays"), body);
        assertTrue(body.contains("/* DRAWBUFFERS:01 */"), body);
        // Line count kept: 3 #extension lines became blanks.
        assertEquals(source.split("\n", -1).length - 1, body.split("\n", -1).length, body);
    }

    @Test
    void fragColorAndGpuShader4Outputs() {
        String out = patch("#version 120\nvarying out vec4 extra;\nvoid main() { gl_FragColor = vec4(1.0); }",
                GlslPatcher.Stage.FRAGMENT);
        assertTrue(out.contains("aetherion_FragData[0] = vec4(1.0);"), out);
        assertTrue(out.contains("\nout vec4 extra;"), out);
    }

    @Test
    void leavesCoreSourcesAlone() {
        String source = "#version 330 core\n#line 2 0\nuniform sampler2D colortex0;\nin vec2 uv;\nout vec4 c;\n"
                + "void main() { c = texture(colortex0, uv); }";
        GlslPatcher.Result result = GlslPatcher.patch(source, GlslPatcher.Stage.FRAGMENT, OPTIONS);
        assertEquals(source.replace("#version 330 core\n", "#version 330 core\n#line 1 " + GlslPatcher.HEADER_SOURCE + "\n"),
                result.source());
        assertTrue(result.patched().isEmpty(), result.patched().toString());
    }

    @Test
    void clampsVersions() {
        assertEquals(330, GlslPatcher.outputVersion(120, 460));
        assertEquals(330, GlslPatcher.outputVersion(150, 460));
        assertEquals(450, GlslPatcher.outputVersion(450, 460));
        assertEquals(410, GlslPatcher.outputVersion(460, 410));
        String out = patch("#version 460 compatibility\nvoid main() { gl_FragData[0] = vec4(0); }", GlslPatcher.Stage.FRAGMENT);
        assertTrue(out.startsWith("#version 460 core\n"), out);
    }

    @Test
    void patchesMacrosButNotIfdefNames() {
        String out = patch("#version 120\n#define OUT gl_FragData[0]\n#ifdef gl_FragColor\n#endif\nvoid main() { OUT = vec4(1.0); }",
                GlslPatcher.Stage.FRAGMENT);
        assertTrue(out.contains("#define OUT aetherion_FragData[0]"), out);
        assertTrue(out.contains("#ifdef gl_FragColor"), out);
    }

    @Test
    void keepsGpuShader4Qualifiers() {
        String out = patch("#version 120\n#extension GL_EXT_gpu_shader4 : enable\nflat varying vec3 normal;\nvoid main() {}",
                GlslPatcher.Stage.VERTEX);
        assertTrue(out.contains("flat out vec3 normal;"), out);
    }

    @Test
    void writesDefinesAndModernNames() {
        GlslPatcher.Options options = new GlslPatcher.Options(460, 1, java.util.Map.of("MC_VERSION", "12101"));
        String out = GlslPatcher.patch("#version 130\nuniform mat4 modelViewMatrix;\nvoid main() {\n"
                + "    gl_Position = projectionMatrix * modelViewMatrix * vec4(vaPosition + vaNormal, 1.0);\n"
                + "    float v = MC_VERSION;\n}", GlslPatcher.Stage.VERTEX, options).source();
        assertTrue(out.contains("#line 1 " + GlslPatcher.HEADER_SOURCE + "\n#define MC_VERSION 12101\n"), out);
        assertTrue(out.contains("uniform mat4 projectionMatrix;"), out);
        assertFalse(out.contains("uniform mat4 modelViewMatrix;\n// ---- end"), "declared by the pack: not again");
        assertEquals(1, out.split("uniform mat4 modelViewMatrix;", -1).length - 1, out);
        assertTrue(out.contains("in vec3 vaPosition;") && out.contains("in vec3 vaNormal;"), out);
    }

    @Test
    void sizesFragDataFromUse() {
        assertEquals(2, GlslPatcher.fragDataSize("gl_FragData[0] = a; gl_FragData[1] = b;", 1));
        assertEquals(3, GlslPatcher.fragDataSize("gl_FragData[0] = a;", 3));
        assertEquals(8, GlslPatcher.fragDataSize("gl_FragData[i] = a;", 1));
        assertEquals(1, GlslPatcher.fragDataSize("gl_FragColor = a;", 1));
    }

    @Test
    void shadowBiasOverloadOnlyInFragment() {
        String vertex = patch("#version 120\nuniform sampler2DShadow s;\nvoid main() { float x = shadow2D(s, vec3(0.0)).r; }",
                GlslPatcher.Stage.VERTEX);
        assertFalse(vertex.contains("float bias"), vertex);
    }

    @Test
    void injectsDimensionFlag() {
        String source = "#version 330 core\nlayout(location = 0) out vec4 c;\n/* main() */\nvoid main() { c = vec4(1.0); }";
        String out = GlslPatcher.injectFlagOutput(source, 1);
        assertTrue(out.contains("void aetherion_packMain() { c = vec4(1.0); }"), out);
        assertTrue(out.contains("/* main() */"), out);
        assertTrue(out.contains("layout(location = 1) out uint aetherion_flagOut;"), out);
        assertTrue(out.endsWith("void main() {\n    aetherion_packMain();\n    aetherion_flagOut = aetherion_dimensionValue;\n}\n"), out);
    }

    @Test
    void alphaTestFindsLocationZero() {
        // gl_FragData packs (Complementary): the patcher's array.
        String legacy = patch("#version 120\nvoid main() { gl_FragData[0] = vec4(1.0); gl_FragData[1] = vec4(0.0); }",
                GlslPatcher.Stage.FRAGMENT);
        assertEquals("aetherion_FragData[0]", GlslPatcher.locationZeroOutput(legacy));
        // The pack's own outputs: the one at location 0, wherever it is declared.
        assertEquals("albedo", GlslPatcher.locationZeroOutput(
                "layout(location = 1) out vec4 normal;\nlayout(location = 0) out vec4 albedo;\nvoid main() {}"));
        assertEquals("outs[0]", GlslPatcher.locationZeroOutput("layout (location=0) out vec4 outs[2];\nvoid main() {}"));
        assertEquals("color", GlslPatcher.locationZeroOutput("out vec4 color;\nvoid main() {}"));
        // Two outputs without locations: not known, so no test is injected.
        String unknown = "out vec4 a;\nout vec4 b;\nvoid main() {}";
        assertEquals(null, GlslPatcher.locationZeroOutput(unknown));
        assertEquals(unknown, GlslPatcher.injectAlphaTest(unknown));
    }

    /** Photon: which output sits at location 0 depends on the program, and one of them has no alpha. */
    @Test
    void alphaTestTakesTheOutputOfTheCompiledBranch() {
        String tested = GlslPatcher.injectAlphaTest("#version 400 core\n#ifdef A\nlayout(location = 0) out vec4 one;\n#else\n"
                + "layout(location = 0) out vec3 two;\n#endif\nvoid main() {}");
        assertTrue(tested.contains("out vec4 one;\n#define aetherion_alphaOutput one\n"), tested);
        assertTrue(!tested.contains("aetherion_alphaOutput two"), tested);
        assertTrue(tested.endsWith("#ifdef aetherion_alphaOutput\n    if (aetherion_alphaOutput.a < aetherion_alphaTest) discard;\n#endif\n}\n"), tested);
    }

    /** Photon packs the light into the first output's alpha and tests the texture itself. */
    @Test
    void alphaTestIsLeftToAPackThatDiscardsItself() {
        String own = "#version 400 core\nlayout(location = 0) out vec4 data;\nvoid main() { if (a < alphaTestRef) { discard; } data = vec4(0.0); }";
        assertEquals(own, GlslPatcher.injectAlphaTest(own));
        String legacy = patch("#version 120\nvoid main() { if (gl_FragCoord.x < 0.0) discard; gl_FragData[0] = vec4(1.0); }",
                GlslPatcher.Stage.FRAGMENT);
        assertTrue(GlslPatcher.injectAlphaTest(legacy).contains("aetherion_FragData[0].a < aetherion_alphaTest"));
    }

    @Test
    void alphaTestRunsAfterThePackAndChainsWithTheFlag() {
        String source = "#version 330 core\nlayout(location = 0) out vec4 c;\nvoid main() { c = vec4(1.0); }";
        String tested = GlslPatcher.injectAlphaTest(source);
        assertTrue(tested.contains("void aetherion_alphaMain() { c = vec4(1.0); }"), tested);
        assertTrue(tested.contains("uniform float aetherion_alphaTest;"), tested);
        assertTrue(tested.endsWith("void main() {\n    aetherion_alphaMain();\n    if (c.a < aetherion_alphaTest) discard;\n}\n"),
                tested);
        // The flag wraps the alpha test: a discarded texel writes no flag either.
        String both = GlslPatcher.injectFlagOutput(tested, 1);
        assertTrue(both.contains("void aetherion_packMain() {\n    aetherion_alphaMain();"), both);
        assertTrue(both.contains("void aetherion_alphaMain() { c = vec4(1.0); }"), both);
        assertEquals(1, both.split("void main\\(\\)", -1).length - 1, both);
    }

    private static final GlslPatcher.Options GEOMETRY = new GlslPatcher.Options(460, 2, java.util.Map.of(),
            new GlslPatcher.Geometry(java.util.List.of("Position", "Color", "UV0", "UV2", "Normal")));

    @Test
    void geometryModeMapsLegacyInputsToTheVertexFormat() {
        String source = """
                #version 120
                attribute vec4 mc_Entity;
                attribute vec4 at_tangent;
                attribute vec3 my_extra;
                varying vec2 lm;
                void main() {
                    gl_Position = ftransform();
                    lm = (gl_TextureMatrix[1] * gl_MultiTexCoord1).xy;
                    vec3 n = gl_NormalMatrix * gl_Normal;
                    vec4 c = gl_Color;
                }""";
        String out = GlslPatcher.patch(source, GlslPatcher.Stage.VERTEX, GEOMETRY).source();
        assertTrue(out.contains("layout(location = 0) in vec3 aetherion_in_Position;"), out);
        assertTrue(out.contains("layout(location = 3) in ivec2 aetherion_in_UV2;"), out);
        assertTrue(out.contains("layout(location = 4) in vec3 aetherion_in_Normal;"), out);
        assertTrue(out.contains("#define aetherion_Vertex vec4(aetherion_in_Position + ChunkOffset, 1.0)"), out);
        assertTrue(out.contains("uniform vec3 ChunkOffset;"), out);
        assertTrue(out.contains("#define AETHERION_FORMAT_UV2"), out);
        assertTrue(out.contains("layout(location = 10) in vec4 mc_Entity;"), out);
        assertTrue(out.contains("layout(location = 12) in vec4 at_tangent;"), out);
        assertTrue(out.contains("layout(location = 15) in vec3 my_extra;"), out);
        // No plain inputs for the old built-ins: they are macros over the format.
        assertFalse(out.contains("in vec4 aetherion_Vertex;") || out.contains("in vec4 aetherion_Color;"), out);
        assertFalse(out.contains("uniform mat4 aetherion_ModelViewMatrix;"), out);
        // The line count of the pack's code is kept (error lines map back to its files).
        String body = out.substring(out.indexOf("// ---- end of geometry inputs ----\n") + 36,
                out.indexOf("\n// ---- Aetherion draw ids ----"));
        assertEquals(source.split("\n", -1).length - 1, body.split("\n", -1).length, out);
    }

    @Test
    void clipDistanceWrapsTheVertexMain() {
        String patched = """
                #version 330 core
                uniform vec3 ChunkOffset;
                void main() { // main
                    gl_Position = vec4(0.0);
                }""";
        String out = GlslPatcher.injectClipDistance(patched);
        assertTrue(out.contains("void aetherion_packMain() { // main"), out);
        assertTrue(out.contains("uniform vec4 aetherion_ClipPlane;"), out);
        assertTrue(out.contains("gl_ClipDistance[0] = dot(vec4(aetherion_in_Position + ChunkOffset, 1.0), aetherion_ClipPlane);"), out);
        assertEquals(1, out.split("uniform vec3 ChunkOffset;", -1).length - 1, out); // not declared twice
        assertTrue(GlslPatcher.injectClipDistance("void main() {}").contains("uniform vec3 ChunkOffset;"));
    }

    @Test
    void aetherionTerrainModeDecodesTheExtendedVertex() {
        String source = """
                #version 120
                attribute vec2 mc_Entity;
                attribute vec4 at_tangent;
                attribute vec2 mc_midTexCoord;
                varying float id;
                void main() {
                    gl_Position = ftransform();
                    id = mc_Entity.x;
                    vec2 lm = gl_MultiTexCoord1.xy;
                }""";
        GlslPatcher.Options options = new GlslPatcher.Options(460, 1, java.util.Map.of(),
                GlslPatcher.Geometry.forAetherionTerrain());
        String out = GlslPatcher.patch(source, GlslPatcher.Stage.VERTEX, options).source();
        assertTrue(out.contains("layout(location = 0) in uvec3 aetherion_in_PositionRaw;"), out);
        assertTrue(out.contains("layout(location = 1) in uint aetherion_in_Material;"), out);
        assertTrue(out.contains("layout(location = 6) in vec3 aetherion_in_Normal;"), out);
        assertTrue(out.contains("#define aetherion_in_Position (vec3(aetherion_in_PositionRaw) * (1.0 / 256.0) - 32.0)"), out);
        assertTrue(out.contains("#define aetherion_Vertex vec4(aetherion_in_Position + ChunkOffset, 1.0)"), out);
        // mc_Entity is not an input any more: a macro of the declared type over the material.
        assertTrue(out.contains("#define mc_Entity vec2(aetherion_entity())"), out);
        assertFalse(out.contains("in vec2 mc_Entity;"), out);
        assertTrue(out.contains("65535u ? -1.0"), out);
        assertTrue(out.contains("layout(location = 12) in vec4 at_tangent;"), out);
        assertTrue(out.contains("layout(location = 11) in vec2 mc_midTexCoord;"), out);
        // Line count kept, so #line mapping still holds.
        String body = out.substring(out.indexOf("// ---- end of geometry inputs ----\n") + 36,
                out.indexOf("\n// ---- Aetherion draw ids ----"));
        assertEquals(source.split("\n", -1).length - 1, body.split("\n", -1).length, out);
    }

    @Test
    void geometryModeReplacesModernDeclarations() {
        String source = """
                #version 330 core
                in vec3 vaPosition;
                in vec4 vaColor;
                in ivec2 vaUV2;
                uniform mat4 modelViewMatrix;
                uniform mat4 projectionMatrix;
                uniform vec3 chunkOffset;
                out vec4 c;
                void main() {
                    gl_Position = projectionMatrix * modelViewMatrix * vec4(vaPosition + chunkOffset, 1.0);
                    c = vaColor * vec4(vec2(vaUV2) / 240.0, 1.0, 1.0);
                }""";
        String out = GlslPatcher.patch(source, GlslPatcher.Stage.VERTEX, GEOMETRY).source();
        assertFalse(out.contains("in vec3 aetherion_m_vaPosition;"), out);
        assertFalse(out.contains("uniform mat4 aetherion_m_modelViewMatrix;"), out);
        assertTrue(out.contains("#define aetherion_m_vaPosition aetherion_in_Position"), out);
        assertTrue(out.contains("#define aetherion_m_chunkOffset ChunkOffset"), out);
        assertTrue(out.contains("aetherion_m_projectionMatrix * aetherion_m_modelViewMatrix"), out);
        assertTrue(out.contains("layout(location = 1) in vec4 aetherion_in_Color;"), out);
    }

    @Test
    void geometryModeWithoutColorOrLightmap() {
        GlslPatcher.Options options = new GlslPatcher.Options(460, 1, java.util.Map.of(),
                new GlslPatcher.Geometry(java.util.List.of("Position", "UV0")));
        String source = """
                #version 120
                varying vec4 c;
                void main() {
                    gl_Position = gl_ProjectionMatrix * gl_ModelViewMatrix * gl_Vertex;
                    c = gl_Color * gl_MultiTexCoord1;
                }""";
        String out = GlslPatcher.patch(source, GlslPatcher.Stage.VERTEX, options).source();
        assertTrue(out.contains("#define aetherion_Color (aetherion_g_ColorModulator)"), out);
        assertTrue(out.contains("#define aetherion_MultiTexCoord1 vec4(vec2(240.0), 0.0, 1.0)"), out);
        assertFalse(out.contains("aetherion_in_Color;"), out);
    }

    /** Phase 7.3: the id uniforms become globals set from the per-vertex draw ids; locals of the same name still compile. */
    @Test
    void drawIdUniformsBecomeGlobalsFromTheVertexAttribute() {
        GlslPatcher.Options options = new GlslPatcher.Options(460, 1, java.util.Map.of(),
                new GlslPatcher.Geometry(java.util.List.of("Position", "Color", "UV0", "UV1", "UV2", "Normal")));
        String vertexSource = "#version 120\nuniform int entityId;\nvarying float e;\nvoid main() {\n"
                + "    e = float(entityId);\n    gl_Position = ftransform();\n}\n";
        String vertex = GlslPatcher.patch(vertexSource, GlslPatcher.Stage.VERTEX, options).source();
        assertTrue(vertex.contains("layout(location = " + GlslPatcher.DRAW_IDS_LOCATION + ") in ivec4 aetherion_DrawIds;"), vertex);
        assertTrue(vertex.contains("flat out ivec4 aetherion_drawIdsV;"), vertex);
        assertTrue(vertex.contains("\nint entityId;\n"), vertex);
        assertFalse(vertex.contains("uniform int entityId"), vertex);
        assertTrue(vertex.contains("void aetherion_idsMain()"), vertex);
        assertTrue(vertex.contains("aetherion_drawIdsV = aetherion_DrawIds;\n    entityId = aetherion_DrawIds.x;\n    aetherion_idsMain();"), vertex);

        String fragmentSource = "#version 120\nuniform int blockEntityId;\nuniform vec4 entityColor;\nvoid main() {\n"
                + "    { int blockEntityId = 3; }\n    gl_FragData[0] = entityColor * float(blockEntityId);\n}\n";
        String fragment = GlslPatcher.patch(fragmentSource, GlslPatcher.Stage.FRAGMENT, options).source();
        assertTrue(fragment.contains("flat in ivec4 aetherion_drawIdsV;"), fragment);
        assertTrue(fragment.contains("\nint blockEntityId;\n") && fragment.contains("\nvec4 entityColor;\n"), fragment);
        assertTrue(fragment.contains("blockEntityId = aetherion_drawIdsV.y;"), fragment);
        assertTrue(fragment.contains("entityColor = vec4((aetherion_drawIdsV.w >> 24) & 255"), fragment);
        assertTrue(fragment.contains("{ int blockEntityId = 3; }"), fragment); // a local of the same name is untouched
    }

    @Test
    void distantHorizonsVerticesReplaceTheBuiltIns() {
        String source = "#version 330 compatibility\nuniform int entityId;\nout vec2 lm;\nvoid main() {\n"
                + "    lm = (gl_TextureMatrix[1] * gl_MultiTexCoord1).xy;\n"
                + "    gl_Position = ftransform() + float(dhMaterialId + entityId) * gl_Color + vec4(gl_Normal, 0.0);\n}";
        for (GlslPatcher.DhVertices vertices : GlslPatcher.DhVertices.values()) {
            GlslPatcher.Options options = new GlslPatcher.Options(460, 1, java.util.Map.of(),
                    GlslPatcher.Geometry.forDistantHorizons(vertices));
            String out = GlslPatcher.patch(source, GlslPatcher.Stage.VERTEX, options).source();
            assertTrue(out.contains("int dhMaterialId = "), out);
            assertTrue(out.contains("const mat4 aetherion_TextureMatrix[3]"), out);
            assertTrue(out.contains("uniform int entityId;"), "no per-vertex draw ids: " + out);
            assertTrue(!out.contains("aetherion_DrawIds") && !out.contains("gl_Color") && !out.contains("ChunkOffset"), out);
            assertEquals(vertices == GlslPatcher.DhVertices.TERRAIN, out.contains("aetherion_dh_ModelOffset"));
            String fragment = GlslPatcher.patch("#version 120\nvoid main() { gl_FragData[0] = gl_Color; }",
                    GlslPatcher.Stage.FRAGMENT, options).source();
            assertTrue(!fragment.contains("aetherion_in_") && !fragment.contains("aetherion_drawIdsV"), fragment);
        }
    }
}
