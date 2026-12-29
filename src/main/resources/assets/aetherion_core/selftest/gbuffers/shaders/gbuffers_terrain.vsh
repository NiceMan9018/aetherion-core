#version 120
// Aetherion self-test (4b.5b): vanilla-style terrain, plus the block id and a check of the
// extended vertex (unit normal, unit tangent at right angles to it, w = +-1, mid UV near the UV; B20:
// the binormal as packs build it, cross(tangent, normal) * w, runs along +v).
attribute vec4 mc_Entity;
attribute vec4 at_tangent;
attribute vec2 mc_midTexCoord;
attribute vec4 at_midBlock;
varying vec4 irisFeatures;
varying vec2 texcoord;
varying vec2 lmcoord;
varying vec4 glcolor;
varying float blockId;
varying float vertexOk;
varying vec3 playerPos;
uniform mat4 gbufferModelViewInverse;

void main() {
    gl_Position = ftransform();
    playerPos = (gbufferModelViewInverse * (gl_ModelViewMatrix * gl_Vertex)).xyz;
    texcoord = (gl_TextureMatrix[0] * gl_MultiTexCoord0).xy;
    lmcoord = (gl_TextureMatrix[1] * gl_MultiTexCoord1).xy;
    glcolor = gl_Color;
    blockId = mc_Entity.x;
    vec3 n = gl_Normal;
    bool ok = abs(length(n) - 1.0) < 0.05 && abs(length(at_tangent.xyz) - 1.0) < 0.05
            && abs(dot(at_tangent.xyz, n)) < 0.05 && abs(abs(at_tangent.w) - 1.0) < 0.01
            && all(lessThan(abs(gl_MultiTexCoord0.xy - mc_midTexCoord), vec2(0.0625)));
    vec3 binormal = cross(at_tangent.xyz, n) * at_tangent.w;
    ok = ok && dot(binormal, -at_midBlock.xyz) * (gl_MultiTexCoord0.y - mc_midTexCoord.y) > 0.0;
    vertexOk = ok ? 1.0 : 0.0;
    // IP.1: (mc_Entity.y: 1 on fluids, at_midBlock.w: light emission, flags seen: 1 emission + 2 entity translucent, 1).
    float flags = 0.0;
#ifdef IRIS_FEATURE_BLOCK_EMISSION_ATTRIBUTE
    flags += 1.0;
#endif
#ifdef IRIS_FEATURE_ENTITY_TRANSLUCENT
    flags += 2.0;
#endif
    irisFeatures = vec4(mc_Entity.y, at_midBlock.w, flags, 1.0);
}
