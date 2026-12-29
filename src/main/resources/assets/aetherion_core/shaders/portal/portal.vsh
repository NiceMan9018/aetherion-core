#version 330 core

// Portal surfaces (stencil mask, depth restore) and the full-screen sky fill of a secondary world.
layout(location = 0) in vec3 a_Position;

uniform mat4 u_Transform;
// Maps clip space back to a camera-relative view ray in the secondary world (sky fill only).
uniform mat4 u_InverseViewProjection;

out vec3 v_Ray;

void main() {
    gl_Position = u_Transform * vec4(a_Position, 1.0);
    vec4 far = u_InverseViewProjection * vec4(gl_Position.xy / gl_Position.w, 1.0, 1.0);
    v_Ray = far.xyz / far.w;
}
