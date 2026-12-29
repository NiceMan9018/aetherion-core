#version 330 core

// Aetherion compact terrain vertex (see TerrainFormat). Equivalent to vanilla's rendertype_solid.vsh.
layout(location = 0) in uvec3 a_Position;
layout(location = 1) in uint a_Material;
layout(location = 2) in vec4 a_Color;
layout(location = 3) in vec2 a_TexCoord;
layout(location = 4) in uvec2 a_Light;
layout(location = 5) in uint a_Flags;

uniform mat4 u_ModelView;
uniform mat4 u_Projection;
uniform vec3 u_RegionOffset;
uniform int u_FogShape;
// Camera-relative plane; only takes effect while GL_CLIP_DISTANCE0 is enabled (secondary worlds seen
// through a portal clip everything between the virtual camera and the exit).
uniform vec4 u_ClipPlane;
uniform sampler2D u_LightTex;
// Meshes made for a pack in Aetherion's format: occlusion in the opacity, no shade by direction yet.
uniform bool u_SeparateAo;

const float SHADE[7] = float[7](0.9, 0.5, 1.0, 0.8, 0.8, 0.6, 0.6);

out float v_FogDistance;
out vec4 v_Color;
out vec2 v_TexCoord;

float fogDistance(vec3 pos, int shape) {
    if (shape == 0) {
        return length(pos);
    }
    return max(length(pos.xz), abs(pos.y));
}

void main() {
    vec3 pos = vec3(a_Position) * (1.0 / 256.0) - 32.0 + u_RegionOffset;
    gl_Position = u_Projection * u_ModelView * vec4(pos, 1.0);
    gl_ClipDistance[0] = dot(vec4(pos, 1.0), u_ClipPlane);
    v_FogDistance = fogDistance(pos, u_FogShape);
    vec4 light = texture(u_LightTex, clamp(vec2(a_Light) / 256.0, vec2(0.5 / 16.0), vec2(15.5 / 16.0)));
    vec4 color = a_Color;
    if (u_SeparateAo && (a_Flags & 8u) == 0u) {
        color = vec4(color.rgb * color.a * SHADE[a_Flags & 7u], 1.0);
    }
    v_Color = color * light;
    v_TexCoord = a_TexCoord;
}
