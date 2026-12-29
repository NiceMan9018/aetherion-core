#version 120
// Aetherion self-test (4b.5c): colortex5 = (renderStage, program marker 6, blockEntityId, 0).
/*
const int colortex5Format = RGBA32F;
*/
uniform sampler2D gtexture;
uniform sampler2D lightmap;
uniform int renderStage;
uniform int blockEntityId;
varying vec2 texcoord;
varying vec2 lmcoord;
varying vec4 glcolor;

/* RENDERTARGETS: 0,5 */
void main() {
    vec4 color = glcolor;
    color *= texture2D(gtexture, texcoord);
    color.rgb *= texture2D(lightmap, lmcoord).rgb;
    // No discard here (2026-12-18): like Complementary, this program leaves the alpha test to the loader.
    gl_FragData[0] = color;
    gl_FragData[1] = vec4(float(renderStage), 6.0, float(blockEntityId), 0.0);
}
