#version 120
// Aetherion self-test (IP.5): as shadow.fsh, with program marker 9.
uniform sampler2D gtexture;
uniform int entityId;
uniform int blockEntityId;
varying vec2 texcoord;
varying float blockId;

void main() {
    vec4 color = texture2D(gtexture, texcoord);
    if (color.a < 0.1) discard;
    gl_FragData[0] = vec4(blockId, 9.0, float(entityId), blockEntityId > 0 ? float(blockEntityId) : 1.0);
}
