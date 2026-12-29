#version 120
// Aetherion self-test (4b.5d): terrain into the shadow map, with its block id.
attribute vec4 mc_Entity;
varying vec2 texcoord;
varying float blockId;

void main() {
    gl_Position = ftransform();
    texcoord = (gl_TextureMatrix[0] * gl_MultiTexCoord0).xy;
    blockId = mc_Entity.x;
}
