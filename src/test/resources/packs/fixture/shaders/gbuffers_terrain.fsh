#version 330 compatibility
#include "/lib/common.glsl"

#ifdef SHADOWS
/* RENDERTARGETS: 0,1,12 */
#else
/* DRAWBUFFERS:0 */
#endif

/*
const int colortex0Format = RGBA16F;
*/
#if QUALITY >= 2
const int colortex12Format = RGB10_A2;
#endif

void main() { gl_FragData[0] = vec4(common_fn(), 1.0); }
