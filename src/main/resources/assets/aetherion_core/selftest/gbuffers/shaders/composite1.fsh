#version 330 compatibility
// Aetherion self-test (6.3): scale.composite1 = 0.5 0.25 0.25 (shaders.properties) draws this pass into
// the centre quarter of the screen only: colortex13 is 1 there and keeps its clear value (0) elsewhere.
/*
const int colortex13Format = RGBA32F;
*/
/* RENDERTARGETS: 13 */
void main() {
    gl_FragData[0] = vec4(1.0, gl_FragCoord.x, gl_FragCoord.y, 1.0);
}
