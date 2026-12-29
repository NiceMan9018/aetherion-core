// Small things every shader needs, declared by the engine so that they always match what it does.

// The first-person hand is drawn into a thin slice of the depth range, in front of all but what touches the eye.
const float HAND_DEPTH = 0.125;

// The depth a surface would have without that.
float handDepth(float depth) {
    return (depth * 2.0 - 1.0) / HAND_DEPTH * 0.5 + 0.5;
}

// Position relative to the camera of a pixel: uv 0..1 over the screen, depth as the depth buffer has it.
vec3 worldPosition(vec2 uv, float depth) {
    vec4 p = frame.viewProjectionInverse * vec4(vec3(uv, depth) * 2.0 - 1.0, 1.0);
    return p.xyz / p.w;
}

// Direction from the camera through a pixel, not normalized.
vec3 worldDirection(vec2 uv) {
    vec4 p = frame.viewProjectionInverse * vec4(uv * 2.0 - 1.0, 1.0, 1.0);
    return p.xyz / p.w;
}

// Distance along the view axis for a depth value.
float linearDepth(float depth) {
    return frame.projection[3][2] / (depth * 2.0 - 1.0 + frame.projection[2][2]);
}

// How far from the camera this world begins in a direction, a unit vector: one seen through a portal is only there, with
// its air, from the portal on.
float wayToEntry(vec3 direction) {
    return frame.entry.w < 0.0 ? -frame.entry.w / max(dot(frame.entry.xyz, direction), 1.0e-3) : 0.0;
}

// Whether a place is on a portal that shows another world: in the depth buffer its surface looks like a wall.
bool onPortal(vec3 position) {
    for (int i = 0; i < frame.portals; i++) {
        if (abs(dot(frame.portalPlane[i], vec4(position, 1.0))) < 0.01 + 4.0e-6 * dot(position, position)) {
            return true;
        }
    }
    return false;
}

// One channel of the four texels around a place, in the order of textureGather, for a picture that does not repeat.
// Ask with this instead: OpenGL 3.3 has no textureGather.
#ifdef HAS_GATHER
#define gather(picture, uv, channel) textureGather(picture, uv, channel)
#else
vec4 gather(sampler2D picture, vec2 uv, int channel) {
    ivec2 size = textureSize(picture, 0);
    ivec2 at = ivec2(floor(uv * vec2(size) - 0.5));
    ivec2 a = clamp(at, ivec2(0), size - 1);
    ivec2 b = clamp(at + 1, ivec2(0), size - 1);
    return vec4(texelFetch(picture, ivec2(a.x, b.y), 0)[channel], texelFetch(picture, b, 0)[channel],
            texelFetch(picture, ivec2(b.x, a.y), 0)[channel], texelFetch(picture, a, 0)[channel]);
}
#endif

// A unit vector in two numbers 0..1 and back (octahedral mapping).
vec2 encodeNormal(vec3 n) {
    n.xy /= abs(n.x) + abs(n.y) + abs(n.z);
    vec2 e = n.z >= 0.0 ? n.xy : (1.0 - abs(n.yx)) * mix(vec2(-1.0), vec2(1.0), greaterThanEqual(n.xy, vec2(0.0)));
    return e * 0.5 + 0.5;
}

vec3 decodeNormal(vec2 e) {
    e = e * 2.0 - 1.0;
    vec3 n = vec3(e, 1.0 - abs(e.x) - abs(e.y));
    float t = max(-n.z, 0.0);
    n.xy += mix(vec2(t), vec2(-t), greaterThanEqual(n.xy, vec2(0.0)));
    return normalize(n);
}
