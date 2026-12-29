#version 430 compatibility
// Once per pipeline: counts its own runs and fills the 3D image.
layout (local_size_x = 1, local_size_y = 1, local_size_z = 1) in;
const ivec3 workGroups = ivec3(1, 1, 1);
layout(r32ui) uniform uimage1D setupImg;
layout(rgba16f) uniform image3D vol;
#ifdef IRIS_FEATURE_SSBO
layout(std430, binding = 0) buffer Buf0 { uint data[]; } buf0;
#endif

void main() {
    imageAtomicAdd(setupImg, 0, 1u);
    imageStore(setupImg, 1, uvec4(22u));
#ifdef IRIS_FEATURE_SSBO
    buf0.data[0] = 7u;
#endif
    for (int z = 0; z < 2; z++) for (int y = 0; y < 2; y++) for (int x = 0; x < 2; x++) {
        imageStore(vol, ivec3(x, y, z), vec4(0.25, 0.5, 0.75, 1.0));
    }
}
