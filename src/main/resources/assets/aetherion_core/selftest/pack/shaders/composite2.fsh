#version 330 core
in vec2 uv;
layout(location = 0) out vec4 outColor;
// Phase 4b.4 check: custom uniforms (shaders.properties), an int built-in and a derived vector.
uniform vec2 aeCheck;
uniform int worldTime;
uniform vec3 sunPosition;
/* RENDERTARGETS: 4 */
/* const int colortex4Format = RGBA32F; */
void main() { outColor = vec4(aeCheck, float(worldTime), sunPosition.y); }
