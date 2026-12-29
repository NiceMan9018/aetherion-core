#version 330 core

// ALPHA_CUTOFF is defined by TerrainProgram for the cutout layers.

uniform sampler2D u_BlockTex;
uniform vec4 u_ColorModulator;
uniform float u_FogStart;
uniform float u_FogEnd;
uniform vec4 u_FogColor;

in float v_FogDistance;
in vec4 v_Color;
in vec2 v_TexCoord;

out vec4 fragColor;

vec4 linearFog(vec4 color, float distance) {
    if (distance <= u_FogStart) {
        return color;
    }
    float amount = distance < u_FogEnd ? smoothstep(u_FogStart, u_FogEnd, distance) : 1.0;
    return vec4(mix(color.rgb, u_FogColor.rgb, amount * u_FogColor.a), color.a);
}

void main() {
    vec4 color = texture(u_BlockTex, v_TexCoord) * v_Color * u_ColorModulator;
#ifdef ALPHA_CUTOFF
    if (color.a < ALPHA_CUTOFF) {
        discard;
    }
#endif
    fragColor = linearFog(color, v_FogDistance);
}
