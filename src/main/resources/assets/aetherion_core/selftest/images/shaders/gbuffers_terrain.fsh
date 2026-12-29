#version 430 compatibility
// A routed geometry program writes an image: every terrain fragment counts itself.
layout(r32ui) uniform uimage2D result;
uniform sampler2D gtexture;
#ifdef IRIS_FEATURE_SSBO
layout(std430, binding = 0) buffer Buf0 { uint data[]; } buf0;
#endif
in vec2 texcoord;
in vec4 glcolor;

/* RENDERTARGETS: 0 */
void main() {
    imageAtomicAdd(result, ivec2(3, 0), 1u);
#ifdef IRIS_FEATURE_SSBO
    atomicAdd(buf0.data[2], 1u);
#endif
    gl_FragData[0] = texture(gtexture, texcoord) * glcolor;
}
