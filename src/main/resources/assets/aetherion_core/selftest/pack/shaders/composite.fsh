#version 120
// Compatibility-profile style on purpose: checks GlslPatcher on the real driver.
uniform sampler2D colortex0;
varying vec2 texcoord;

/* DRAWBUFFERS:0 */
// Inverts the scene: checks colortex0 input, the write side and the flip.
void main() {
    gl_FragData[0] = vec4(1.0 - texture2D(colortex0, texcoord).rgb, 1.0);
}
