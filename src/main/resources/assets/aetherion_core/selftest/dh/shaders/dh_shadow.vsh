#version 330 compatibility
flat out int material;
void main() {
    gl_Position = gl_ProjectionMatrix * gl_ModelViewMatrix * gl_Vertex;
    material = dhMaterialId;
}
