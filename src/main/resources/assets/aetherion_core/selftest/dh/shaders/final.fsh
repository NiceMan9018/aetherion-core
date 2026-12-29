#version 330 compatibility
uniform sampler2D colortex0;
in vec2 uv;
out vec4 screen;
void main() {
    screen = vec4(texture(colortex0, uv).rgb, 1.0);
}
