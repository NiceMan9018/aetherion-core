#version 330 compatibility
uniform mat4 gbufferModelViewInverse;
uniform vec3 cameraPosition;
uniform mat4 dhProjection;
out vec4 color;
out float height;
flat out int material;
void main() {
    vec4 view = gl_ModelViewMatrix * gl_Vertex;
    gl_Position = dhProjection * view;
    height = (gbufferModelViewInverse * view).y + cameraPosition.y;
    color = gl_Color;
    material = dhMaterialId;
}
