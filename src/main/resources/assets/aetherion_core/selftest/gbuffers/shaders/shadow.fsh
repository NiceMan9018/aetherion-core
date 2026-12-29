#version 120
// Aetherion self-test (4b.5d, 4c.1): shadowcolor0 = (mc_Entity.x, program marker 7, entityId, blockEntityId or 1).
/*
const int shadowMapResolution = 1024;
const float shadowDistance = 64.0;
const int shadowcolor0Format = RGBA32F;
const bool shadowHardwareFiltering = true;
*/
uniform sampler2D gtexture;
uniform int entityId;
uniform int blockEntityId;
varying vec2 texcoord;
varying float blockId;

void main() {
    vec4 color = texture2D(gtexture, texcoord);
    if (color.a < 0.1) discard;
    gl_FragData[0] = vec4(blockId, 7.0, float(entityId), blockEntityId > 0 ? float(blockEntityId) : 1.0);
}
