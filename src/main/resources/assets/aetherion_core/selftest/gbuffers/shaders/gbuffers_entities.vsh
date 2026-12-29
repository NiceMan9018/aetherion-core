#version 120
// Aetherion self-test (4b.5): vanilla-style geometry plus a marker in colortex5.
varying vec2 texcoord;
varying vec2 lmcoord;
varying vec4 glcolor;
// mc_midTexCoord: the centre of the quad's texture coordinates (raw, before the texture matrix).
attribute vec2 mc_midTexCoord;
varying vec2 rawTexcoord;
varying vec2 midcoord;
attribute vec4 at_tangent;
varying vec3 rawPosition;
varying vec3 rawNormal;
varying vec4 tangent;

void main() {
    gl_Position = ftransform();
    texcoord = (gl_TextureMatrix[0] * gl_MultiTexCoord0).xy;
    lmcoord = (gl_TextureMatrix[1] * gl_MultiTexCoord1).xy;
    glcolor = gl_Color;
    rawTexcoord = gl_MultiTexCoord0.xy;
    midcoord = mc_midTexCoord;
    rawPosition = gl_Vertex.xyz;
    rawNormal = gl_Normal;
    tangent = at_tangent;
}
