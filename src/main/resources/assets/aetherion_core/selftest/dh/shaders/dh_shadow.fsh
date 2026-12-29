#version 330 compatibility
flat in int material;
/* RENDERTARGETS: 0 */
layout(location = 0) out vec4 data;
void main() {
    data = vec4(float(material), 1.0, 0.0, 1.0);
}
