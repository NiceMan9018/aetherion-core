package com.NiceMan9018.AetherionCore.aetherion_core.shader.pipeline;

import com.NiceMan9018.AetherionCore.aetherion_core.shader.pack.ProgramDirectives;
import com.NiceMan9018.AetherionCore.aetherion_core.shader.pack.ProgramSource;
import com.NiceMan9018.AetherionCore.aetherion_core.shader.pack.SourceAssembler;
import java.util.List;

/**
 * Aetherion's own program for geometry a pack has no program for, not even down the fallback chain
 * (Phase 4b.5): vanilla's look (texture × vertex colour × lightmap, alpha cut at 0.1) written to
 * {@code colortex0}, so those draws still show instead of vanishing from the G-buffer.
 */
final class FallbackProgram {
    private static final String VERTEX = """
            #version 120
            varying vec2 texcoord;
            varying vec2 lmcoord;
            varying vec4 glcolor;
            void main() {
                gl_Position = ftransform();
                texcoord = (gl_TextureMatrix[0] * gl_MultiTexCoord0).xy;
                lmcoord = (gl_TextureMatrix[1] * gl_MultiTexCoord1).xy;
                glcolor = gl_Color;
            }
            """;
    private static final String FRAGMENT = """
            #version 120
            uniform sampler2D gtexture;
            uniform sampler2D lightmap;
            varying vec2 texcoord;
            varying vec2 lmcoord;
            varying vec4 glcolor;
            void main() {
                vec4 color = glcolor;
            #ifdef AETHERION_FORMAT_UV0
                color *= texture2D(gtexture, texcoord);
            #endif
            #ifdef AETHERION_FORMAT_UV2
                color.rgb *= texture2D(lightmap, lmcoord).rgb;
            #endif
                if (color.a < 0.1) discard;
                gl_FragData[0] = color;
            }
            """;

    private FallbackProgram() {
    }

    static ProgramSource source(String program) {
        List<String> files = List.of("<aetherion fallback for " + program + ">");
        return new ProgramSource(program, "", new SourceAssembler.Assembled(VERTEX, files), null,
                new SourceAssembler.Assembled(FRAGMENT, files), ProgramDirectives.NONE);
    }
}
