#version 330 compatibility
in vec4 color;
/* RENDERTARGETS: 0 */
layout(location = 0) out vec4 scene;
void main() {
    scene = color;
}
