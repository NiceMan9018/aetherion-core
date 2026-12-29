#version 330 compatibility
in vec4 color;
in vec3 playerPos;
in vec2 light;
flat in vec3 normal;
flat in int material;
/* RENDERTARGETS: 0,5,6 */
layout(location = 0) out vec4 scene;
layout(location = 1) out vec4 position;
layout(location = 2) out vec4 data;
void main() {
    scene = vec4(color.rgb * (0.75 + 0.25 * normal.y), 1.0);
    position = vec4(playerPos, 1.0);
    data = vec4(float(material), dot(normal, vec3(1.0, 2.0, 3.0)), light);
}
