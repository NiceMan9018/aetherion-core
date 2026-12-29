// Aetherion self-test pack: full-screen quad shared by every pass.
in vec3 vaPosition;
in vec2 vaUV0;
uniform mat4 projectionMatrix;
uniform mat4 modelViewMatrix;
out vec2 uv;

void main() {
    gl_Position = projectionMatrix * modelViewMatrix * vec4(vaPosition, 1.0);
    uv = vaUV0;
}
