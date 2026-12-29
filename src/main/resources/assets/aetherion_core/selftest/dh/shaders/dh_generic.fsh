#version 330 compatibility
uniform sampler2D lightmap;
in vec4 color;
in vec3 playerPos;
in vec2 light;
flat in vec3 normal;
flat in int material;
/* RENDERTARGETS: 0,5,6,11 */
layout(location = 0) out vec4 scene;
layout(location = 1) out vec4 position;
layout(location = 2) out vec4 data;
layout(location = 3) out vec4 box;
// As dh_terrain; position.a tells them apart. box: material, light map, red, 1.
void main() {
    scene = vec4(color.rgb, 1.0);
    position = vec4(playerPos, 0.6);
    data = vec4(float(material), dot(normal, vec3(1.0, 2.0, 3.0)), light);
    box = vec4(float(material), texture(lightmap, light).g, color.r, 1.0);
}
