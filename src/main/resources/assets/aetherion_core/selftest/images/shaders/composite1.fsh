#version 430 compatibility
// A full-screen pass reads the 3D float image through its (filtering) sampler and records it.
layout(r32ui) uniform uimage2D result;
uniform sampler3D volSampler;
uniform sampler2D colortex0;
#ifdef IRIS_FEATURE_SSBO
layout(std430, binding = 0) buffer Buf0 { uint data[]; } buf0;
#endif
#ifdef IRIS_FEATURE_SSBO
layout(std430, binding = 1) buffer Buf1 { uint data[]; } buf1;
layout(std430, binding = 2) readonly buffer Buf2 { uint data[]; } buf2;
#endif
in vec2 texcoord;

/* RENDERTARGETS: 0 */
void main() {
    if (all(lessThan(gl_FragCoord.xy, vec2(1.0)))) {
        imageStore(result, ivec2(4, 0), uvec4(uint(texture(volSampler, vec3(0.5)).g * 100.0 + 0.5)));
        imageStore(result, ivec2(5, 0), uvec4(77u));
#ifdef IRIS_FEATURE_SSBO
        buf0.data[3] += 1u;
        buf0.data[4] = buf2.data[0];
        buf0.data[5] = uint(buf1.data.length());
        buf0.data[6] = buf0.data[0];
#endif
    }
    gl_FragData[0] = texture(colortex0, texcoord);
}
