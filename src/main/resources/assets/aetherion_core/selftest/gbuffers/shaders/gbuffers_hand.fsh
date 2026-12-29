#version 120
// Aetherion self-test (4c.2): colortex5 = (renderStage, program marker 8, depth, 1).
uniform sampler2D gtexture;
uniform int renderStage;
varying vec2 texcoord;
varying vec4 glcolor;

/* RENDERTARGETS: 0,5 */
void main() {
    vec4 color = texture2D(gtexture, texcoord) * glcolor;
    if (color.a < 0.1) discard;
    gl_FragData[0] = color;
    gl_FragData[1] = vec4(float(renderStage), 8.0, gl_FragCoord.z, 1.0);
}
