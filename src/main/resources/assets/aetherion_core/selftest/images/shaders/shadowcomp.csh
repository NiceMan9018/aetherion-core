#version 430 compatibility
// After the shadow pass: did it write, and can a compute read setup's image through its sampler?
layout (local_size_x = 1, local_size_y = 1, local_size_z = 1) in;
const ivec3 workGroups = ivec3(1, 1, 1);
layout(r32ui) uniform uimage2D shadowCount;
layout(r32ui) uniform uimage2D result;
uniform usampler1D setupSampler;

void main() {
    imageStore(result, ivec2(0, 0), uvec4(imageLoad(shadowCount, ivec2(0)).r > 0u ? 1u : 0u));
    imageStore(result, ivec2(1, 0), uvec4(texelFetch(setupSampler, 1, 0).r));
}
