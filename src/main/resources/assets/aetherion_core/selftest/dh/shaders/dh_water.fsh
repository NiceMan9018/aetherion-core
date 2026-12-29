#version 330 compatibility
uniform sampler2D depthtex0;
uniform sampler2D dhDepthTex;
uniform sampler2D dhDepthTex1;
in vec4 color;
in float height;
flat in int material;
/* RENDERTARGETS: 0,8 */
layout(location = 0) out vec4 scene;
layout(location = 1) out vec4 data;
// data: material, height in the world, distance in depth to what lies behind, 1.
void main() {
    ivec2 pixel = ivec2(gl_FragCoord.xy);
    if (texelFetch(depthtex0, pixel, 0).r < 1.0) discard;
    float behind = texelFetch(dhDepthTex1, pixel, 0).r;
    // Both textures are the depth without the water here.
    bool same = texelFetch(dhDepthTex, pixel, 0).r == behind;
    scene = color;
    data = vec4(float(material), height, same ? behind - gl_FragCoord.z : -1.0, 1.0);
}
