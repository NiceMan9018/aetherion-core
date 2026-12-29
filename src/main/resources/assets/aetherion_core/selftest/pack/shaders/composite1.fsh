#version 330 core
in vec2 uv;
layout(location = 0) out vec4 outColor;
uniform usampler2D aetherion_dimension;
/* RENDERTARGETS: 3 */
/* const int colortex3Format = R8; */
// 1 where a secondary world shows, from the dimension flag.
void main() { outColor = vec4(texelFetch(aetherion_dimension, ivec2(gl_FragCoord.xy), 0).r != 0u ? 1.0 : 0.0); }
