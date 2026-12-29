#version 330 compatibility
/*
const int colortex5Format = RGBA32F;
const int colortex6Format = RGBA16F;
const int colortex7Format = RGBA32F;
const int colortex8Format = RGBA32F;
const int colortex9Format = RGBA32F;
const int colortex10Format = RGBA32F;
const int colortex11Format = RGBA32F;
const vec4 colortex11ClearColor = vec4(0.0, 0.0, 0.0, 0.0);
const int shadowcolor0Format = RGBA16F;
const vec4 shadowcolor0ClearColor = vec4(0.0, 0.0, 0.0, 0.0);
const vec4 colortex8ClearColor = vec4(0.0, 0.0, 0.0, 0.0);
const vec4 colortex5ClearColor = vec4(0.0, 0.0, 0.0, 0.0);
const vec4 colortex6ClearColor = vec4(0.0, 0.0, 0.0, 0.0);
*/
const int shadowMapResolution = 1024;
const float shadowDistance = 256.0;
const float shadowNearPlane = -1.0;
const float shadowFarPlane = -1.0;
uniform mat4 shadowModelView;
uniform mat4 shadowProjection;
uniform sampler2D shadowtex0;
uniform sampler2D shadowtex1;
uniform sampler2D shadowcolor0;
uniform sampler2D colortex5;
uniform sampler2D depthtex0;
uniform sampler2D dhDepthTex;
uniform sampler2D dhDepthTex1;
uniform mat4 gbufferProjectionInverse;
uniform mat4 gbufferModelViewInverse;
uniform mat4 dhProjectionInverse;
in vec2 uv;
/* RENDERTARGETS: 7,9,10 */
layout(location = 0) out vec4 result;
layout(location = 1) out vec4 distant;
layout(location = 2) out vec4 inShadow;
vec3 player(mat4 inverseProjection, float depth) {
    vec4 view = inverseProjection * vec4(vec3(uv, depth) * 2.0 - 1.0, 1.0);
    return (gbufferModelViewInverse * vec4(view.xyz / view.w, 1.0)).xyz;
}
// x: distant position from its depth against the drawn one, relative; y: height of the world above it; z, w: both depths.
void main() {
    vec4 drawn = texelFetch(colortex5, ivec2(gl_FragCoord.xy), 0);
    float far = texelFetch(dhDepthTex1, ivec2(gl_FragCoord.xy), 0).r;
    float near = texelFetch(depthtex0, ivec2(gl_FragCoord.xy), 0).r;
    float error = drawn.a > 0.5 ? length(player(dhProjectionInverse, far) - drawn.xyz) / length(drawn.xyz) : 0.0;
    distant = vec4(texelFetch(dhDepthTex, ivec2(gl_FragCoord.xy), 0).r, far, -1.0 / shadowProjection[2][2], 1.0);
    // Distant terrain farther than the world's reaches: blocks below the shadow map's surface, the same
    // without translucent casters, the material there, 1. Only DH can have drawn it into the map.
    inShadow = vec4(0.0);
    vec4 light = shadowProjection * shadowModelView * vec4(drawn.xyz, 1.0);
    if (drawn.a > 0.9 && length(drawn.xz) > 160.0 && all(lessThan(abs(light.xyz), vec3(0.99)))) {
        vec3 map = light.xyz * 0.5 + 0.5;
        ivec2 texel = ivec2(map.xy * 1024.0);
        float blocks = -2.0 / shadowProjection[2][2];
        inShadow = vec4((map.z - texelFetch(shadowtex0, texel, 0).r) * blocks,
                (map.z - texelFetch(shadowtex1, texel, 0).r) * blocks, texelFetch(shadowcolor0, texel, 0).r, 1.0);
    }
    result = vec4(error, player(gbufferProjectionInverse, near).y - drawn.y, far, near);
}
