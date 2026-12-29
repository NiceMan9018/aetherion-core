#version 330 core
in vec2 uv;
layout(location = 0) out vec4 outColor;
uniform sampler2D colortex0;
/* RENDERTARGETS: 0 */
// Pass-through: checks that deferred output is copied back before translucents.
void main() { outColor = texture(colortex0, uv); }
