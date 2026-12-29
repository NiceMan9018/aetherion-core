#include "glsl/lib/air.glsl"
#include "glsl/lib/layer.glsl"
// A world behind a portal is in the picture already, with its own light and air. What lies before the portal goes over
// that: the air of the world the player is in, and its clouds.
void main() {
    vec3 color = texelFetch(behind, ivec2(gl_FragCoord.xy), 0).rgb;
    vec3 position = worldPosition(uv, texture(depth, uv).r); // of the portal
    color = throughAir(color, position);
#if CLOUDS
    vec4 cloud = texture(clouds, uv);
    color = mix(color, color * cloud.a + cloud.rgb, behindClouds(position));
#endif
    scene = vec4(color, 1.0);
}
