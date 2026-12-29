#version 330 core
in vec2 uv;
layout(location = 0) out vec4 outColor;
uniform sampler2D colortex0;
uniform sampler2D colortex3;

// Phase 6.1: options set through the pack settings screen. AE_MARK draws an 8x8 corner mark
// (1 blue, 2 green) at the bottom left; AE_BRIGHT only exists to be switched by the profile.
#define AE_MARK 0 // [0 1 2]
//#define AE_BRIGHT
#define AE_LEVEL 4 // [1 2 3 4 5 6 7 8]

// Red over secondary worlds, the (inverted) scene elsewhere.
void main() {
    vec3 color = texture(colortex3, uv).r > 0.5 ? vec3(1.0, 0.0, 0.0) : texture(colortex0, uv).rgb;
#ifdef AE_BRIGHT
    color *= 1.0;
#endif
    if (AE_MARK > 0 && gl_FragCoord.x < 8.0 && gl_FragCoord.y < 8.0) {
        color = AE_MARK == 1 ? vec3(0.0, 0.0, 1.0) : vec3(0.0, 1.0, 0.0);
    }
    outColor = vec4(color, 1.0 + 0.0 * float(AE_LEVEL));
}
