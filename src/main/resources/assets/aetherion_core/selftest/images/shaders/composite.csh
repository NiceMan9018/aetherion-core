#version 430 compatibility
// A composite pass with no fragment program: runs after shadowcomp, sees what it wrote.
layout (local_size_x = 1, local_size_y = 1, local_size_z = 1) in;
const ivec3 workGroups = ivec3(1, 1, 1);
layout(r32ui) uniform uimage2D result;

void main() {
    imageStore(result, ivec2(2, 0), uvec4(imageLoad(result, ivec2(0, 0)).r == 1u ? 1u : 0u));
}
