#version 120
// Aetherion self-test (4b.5): colortex5 = (renderStage, program marker 3).
/*
const int colortex5Format = RGBA32F;
*/
uniform sampler2D gtexture;
uniform sampler2D lightmap;
uniform int renderStage;
varying vec2 texcoord;
varying vec2 lmcoord;
varying vec4 glcolor;

/* RENDERTARGETS: 0,5 */
void main() {
    vec4 color = glcolor;
    color *= texture2D(gtexture, texcoord);

    if (color.a < 0.1) discard;
    gl_FragData[0] = color;
    gl_FragData[1] = vec4(float(renderStage), 3.0, 0.0, 1.0);
}
