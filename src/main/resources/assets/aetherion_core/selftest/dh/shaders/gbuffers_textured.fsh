#version 330 compatibility
uniform sampler2D gtexture;
in vec2 uv;
in vec4 color;
/* RENDERTARGETS: 0 */
layout(location = 0) out vec4 scene;
void main() {
    scene = texture(gtexture, uv) * color;
    if (scene.a < 0.1) discard;
}
