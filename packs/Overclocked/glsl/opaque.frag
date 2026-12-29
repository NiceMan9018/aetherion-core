#include "glsl/lib/varyings.glsl"
#include "glsl/lib/shimmer.glsl"
// What is there: colour, direction, the game's light and the kind of block. Lit later, once per pixel.
void main() {
    vec4 color = drawnTexture(uv) * tint;
    if (cutOut(color.a)) {
        discard;
    }
    color.rgb = mix(color.rgb, overlay.rgb, overlay.a);
#ifdef VERTEX_TERRAIN
    albedo = vec4(color.rgb, occlusion);
    material = uvec2(blockMaterial, uint(emission * 255.0 + 0.5));
#else
    albedo = color;
#if defined(DRAW_GLINT)
    albedo = vec4(vec3(0.0), shimmerHue(color.rgb)); // nothing is added to the colour, the alpha is replaced
    material = uvec2(0u, shimmerStrength(color.rgb)); // the kind of what is there stays
#elif defined(DRAW_GLOW)
    float strength = color.a * min(max(color.r, max(color.g, color.b)) * 1.6, 1.0);
    if (strength < 0.04) {
        discard;
    }
    albedo = vec4(color.rgb, 1.0) * strength; // over what is there
    material = uvec2(MATERIAL_GLOW, uint(255.0 * strength));
#else
    material = uvec2(blockMaterial, 0u);
#endif
#endif
#if defined(VERTEX_TERRAIN) || defined(HAS_NORMAL)
    vec3 n = normal;
#else
    vec3 n = normalize(cross(dFdx(position), dFdy(position)));
    n *= dot(n, position) > 0.0 ? -1.0 : 1.0;
#endif
    surface = vec4(encodeNormal(n), light);
}
