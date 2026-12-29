#version 430 compatibility
// Every shadow vertex counts itself (the voxel writes of the real packs happen here too).
layout(r32ui) uniform uimage2D shadowCount;
layout(r32ui) uniform uimage2D result;
uniform int renderStage;
#ifdef IRIS_FEATURE_SSBO
layout(std430, binding = 0) buffer Buf0 { uint data[]; } buf0;
#endif
out vec2 texcoord;

void main() {
    gl_Position = ftransform();
    texcoord = (gl_TextureMatrix[0] * gl_MultiTexCoord0).xy;
    imageAtomicAdd(shadowCount, ivec2(0), 1u);
#ifdef IRIS_FEATURE_SSBO
    atomicAdd(buf0.data[1], 1u);
#endif
    // result[6]: shadow vertices drawn with a terrain renderStage (Complementary voxelizes only those).
    if (renderStage == MC_RENDER_STAGE_TERRAIN_SOLID || renderStage == MC_RENDER_STAGE_TERRAIN_CUTOUT
            || renderStage == MC_RENDER_STAGE_TERRAIN_CUTOUT_MIPPED) {
        imageAtomicAdd(result, ivec2(6, 0), 1u);
    }
}
