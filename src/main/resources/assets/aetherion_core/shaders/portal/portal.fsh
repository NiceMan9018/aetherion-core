#version 330 core

uniform vec4 u_FogColor;
uniform vec4 u_SkyColor;
// 1: blend from the fog colour at the horizon to the sky colour overhead; 0: flat fog colour.
uniform int u_SkyGradient;
// Nothing is written nearer than this.
uniform float u_MinDepth;

in vec3 v_Ray;

out vec4 fragColor;

void main() {
    gl_FragDepth = max(gl_FragCoord.z, u_MinDepth);
    if (u_SkyGradient == 0) {
        fragColor = vec4(u_FogColor.rgb, 1.0);
        return;
    }
    float up = normalize(v_Ray).y;
    fragColor = vec4(mix(u_FogColor.rgb, u_SkyColor.rgb, smoothstep(-0.05, 0.35, up)), 1.0);
}
