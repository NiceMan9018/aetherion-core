#version 330 compatibility
// Aetherion self-test (4b.6b): colortex9 = (aetherion_worldCameraPosition[flag], flag). The world
// arrays and the dimension flag reach a full-screen pass; nothing else is drawn.
/*
const int colortex9Format = RGBA32F;
const int colortex10Format = RGBA32F;
*/
uniform usampler2D aetherion_dimension;
uniform vec3 aetherion_worldCameraPosition[8];
uniform sampler2D depthtex0;
uniform sampler2D depthtex1;
uniform sampler2D depthtex2;
in vec2 texcoord;

/* RENDERTARGETS: 9,10 */
void main() {
    uint flag = texelFetch(aetherion_dimension, ivec2(gl_FragCoord.xy), 0).r;
    gl_FragData[0] = vec4(aetherion_worldCameraPosition[min(flag, 7u)], float(flag));
    // 4c.2: colortex10 = (depthtex0, depthtex1, depthtex2, 1); the hand is in 0 (and 1 when solid), never in 2.
    gl_FragData[1] = vec4(texture(depthtex0, texcoord).r, texture(depthtex1, texcoord).r, texture(depthtex2, texcoord).r, 1.0);
}
