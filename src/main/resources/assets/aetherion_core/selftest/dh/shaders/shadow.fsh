#version 330 compatibility
/* RENDERTARGETS: 0 */
layout(location = 0) out vec4 data;
void main() {
    data = vec4(-1.0, 0.0, 0.0, 1.0); // the world's terrain
}
