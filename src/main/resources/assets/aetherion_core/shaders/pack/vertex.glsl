// What a vertex is, whatever drew it: the pack's vertex shader calls readVertex() and never sees a vertex format.
// VERTEX_TERRAIN: Aetherion's own terrain. HAS_*: what the game's vertex format carries.

struct WorldVertex {
    vec3 position;   // relative to the camera, world axes
    vec3 normal;     // unit, world axes; zero where the geometry has none
    vec4 color;      // tint in sRGB, and opacity
    float occlusion; // the game's smooth lighting: 1 open, darker in corners
    vec2 uv;
    vec2 light;      // block light and sky light, 0..1
    vec4 overlay;    // colour and amount: red while hurt, white before an explosion
    uint material;   // MATERIAL_*, 0 for any other block; MATERIAL_ENTITY, MATERIAL_HAND
    uint mob;        // MOB_*, 0 for any other and for what is no entity
    float emission;  // the block's own light, 0..1
    float height;    // where the vertex is in its block: 0 at the bottom, 1 at the top; 0 for what is no block
};

// A frame may be shifted by part of a pixel, for packs that add up several.
vec4 aetherion_shifted(vec4 p) {
#ifndef STAGE_SHADOW
    p.xy += frame.jitter * p.w;
#endif
    return p;
}

uniform mat4 aetherion_modelView;
uniform mat4 aetherion_projection;

#ifdef VERTEX_TERRAIN

layout(location = 0) in uvec3 aetherion_position;
layout(location = 1) in uint aetherion_material;
layout(location = 2) in vec4 aetherion_color;
layout(location = 3) in vec2 aetherion_uv;
layout(location = 4) in uvec2 aetherion_light;
layout(location = 5) in uint aetherion_flags;
uniform vec3 aetherion_regionOffset;
uniform vec4 aetherion_clipPlane;

const vec3 AETHERION_FACES[7] = vec3[7](vec3(0.0), vec3(0.0, -1.0, 0.0), vec3(0.0, 1.0, 0.0), vec3(0.0, 0.0, -1.0),
        vec3(0.0, 0.0, 1.0), vec3(-1.0, 0.0, 0.0), vec3(1.0, 0.0, 0.0));

vec3 aetherion_normal(uint flags) {
    uint face = flags & 7u;
    if (face != 0u) {
        return AETHERION_FACES[face];
    }
    vec2 e = vec2(flags >> 4 & 63u, flags >> 10 & 63u) / 31.0 - 1.0; // octahedral, 6 bits each
    vec3 n = vec3(e, 1.0 - abs(e.x) - abs(e.y));
    float t = max(-n.z, 0.0);
    n.xy += mix(vec2(t), vec2(-t), greaterThanEqual(n.xy, vec2(0.0)));
    return normalize(n);
}

WorldVertex readVertex() {
    WorldVertex v;
    v.position = vec3(aetherion_position) * (1.0 / 256.0) - 32.0 + aetherion_regionOffset;
    v.normal = aetherion_normal(aetherion_flags);
#ifdef DRAW_TRANSLUCENT_TERRAIN
    bool fluid = (aetherion_flags & 8u) != 0u; // a fluid's vertices carry opacity, a block's its occlusion
    v.color = vec4(aetherion_color.rgb, fluid ? aetherion_color.a : 1.0);
    v.occlusion = fluid ? 1.0 : aetherion_color.a;
#else
    v.color = vec4(aetherion_color.rgb, 1.0);
    v.occlusion = aetherion_color.a;
#endif
    v.uv = aetherion_uv;
    v.light = min(vec2(aetherion_light) * (1.0 / 240.0), vec2(1.0));
    v.overlay = vec4(0.0);
    v.material = aetherion_material & 255u;
    v.mob = 0u;
    v.emission = float(aetherion_material >> 8 & 15u) * (1.0 / 15.0);
    v.height = float(aetherion_material >> 12 & 15u) * (1.0 / 15.0);
    return v;
}

// Where the vertex goes on the screen (or in the shadow map); the pack may have moved it.
vec4 clipPosition(WorldVertex v) {
    gl_ClipDistance[0] = dot(vec4(v.position, 1.0), aetherion_clipPlane);
    return aetherion_shifted(aetherion_projection * (aetherion_modelView * vec4(v.position, 1.0)));
}

#else

uniform mat4 aetherion_textureMatrix;
uniform vec4 aetherion_tint;
uniform vec3 aetherion_line; // the target's size and the line's width in pixels
uniform int aetherion_hand;
#if defined(MOB_NAMES) && !defined(STAGE_SHADOW)
#define AETHERION_MOBS
layout(location = 9) in ivec4 aetherion_DrawIds; // GlslPatcher.DRAW_IDS_LOCATION
#endif

WorldVertex readVertex() {
    WorldVertex v;
    vec4 eye = aetherion_modelView * vec4(Position, 1.0);
#ifdef STAGE_SHADOW
    v.position = Position; // the shadow camera's modelview turns world axes straight into its own
#else
    v.position = (frame.viewInverse * eye).xyz;
#endif
#if defined(HAS_NORMAL) && !defined(DRAW_LINES)
    vec3 n = mat3(frame.viewInverse) * (mat3(aetherion_modelView) * Normal);
#ifdef STAGE_SHADOW
    n = Normal;
#endif
    float len = dot(n, n);
    v.normal = len > 1.0e-6 ? n * inversesqrt(len) : vec3(0.0);
#else
    v.normal = vec3(0.0);
#endif
#ifdef HAS_COLOR
    v.color = Color * aetherion_tint;
#else
    v.color = aetherion_tint;
#endif
    v.occlusion = 1.0;
#ifdef HAS_UV
    v.uv = (aetherion_textureMatrix * vec4(UV0, 0.0, 1.0)).xy;
#else
    v.uv = vec2(0.0);
#endif
#ifdef HAS_LIGHT
    v.light = clamp(vec2(UV2) * (1.0 / 240.0), 0.0, 1.0);
#else
    v.light = vec2(1.0);
#endif
#ifdef HAS_OVERLAY
    v.overlay = UV1.y < 8 ? vec4(1.0, 0.0, 0.0, 0.302) : vec4(1.0, 1.0, 1.0, float(UV1.x) * 0.05);
#else
    v.overlay = vec4(0.0);
#endif
    v.material = aetherion_hand != 0 ? MATERIAL_HAND : MATERIAL_ENTITY;
#ifdef AETHERION_MOBS
    v.mob = uint(max(aetherion_DrawIds.x, 0));
#else
    v.mob = 0u;
#endif
    v.emission = 0.0;
    v.height = 0.0;
    return v;
}

vec4 clipPosition(WorldVertex v) {
#ifdef DRAW_LINES
    // A line comes as four vertices without width: each is moved sideways on the screen by half of it.
    mat4 toClip = aetherion_projection * aetherion_modelView;
    vec4 from = toClip * vec4(Position, 1.0);
    vec4 to = toClip * vec4(Position + Normal, 1.0);
    vec2 along = (to.xy / to.w - from.xy / from.w) * aetherion_line.xy;
    vec2 side = normalize(vec2(-along.y, along.x)) * aetherion_line.z / aetherion_line.xy;
    side *= side.x < 0.0 ? -1.0 : 1.0;
    from.xy += (gl_VertexID % 2 == 0 ? side : -side) * from.w;
    from.z -= 0.002 * from.w; // in front of the edge it marks
    return aetherion_shifted(from);
#else
    return aetherion_shifted(aetherion_projection * (aetherion_modelView * vec4(Position, 1.0)));
#endif
}

#endif
