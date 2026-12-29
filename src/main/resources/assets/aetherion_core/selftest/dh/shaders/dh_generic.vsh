#version 330 compatibility
// What DH's boxes (clouds, beacon beams) give the pack, for the self-test to read back.
uniform mat4 gbufferModelViewInverse;
out vec4 color;
out vec3 playerPos;
out vec2 light;
flat out vec3 normal;
flat out int material;
void main() {
    vec4 view = gl_ModelViewMatrix * gl_Vertex;
    gl_Position = gl_ProjectionMatrix * view;
    playerPos = (gbufferModelViewInverse * view).xyz;
    light = (gl_TextureMatrix[1] * gl_MultiTexCoord1).xy;
    normal = gl_Normal;
    color = gl_Color;
    material = dhMaterialId;
}
