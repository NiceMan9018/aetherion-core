#version 120
// Aetherion self-test (4b.5b): colortex5 = (renderStage, program marker 1, mc_Entity.x, vertex check).
// 4b.5d: colortex7 = (blocks between this fragment and shadowtex0's depth towards the light,
// 1 where shadowtex1 is deeper than shadowtex0 (translucent terrain above), 1 inside the shadow map, 1).
/*
const int colortex5Format = RGBA32F;
const int colortex7Format = RGBA32F;
const int colortex8Format = RGBA32F;
const int colortex11Format = RGBA32F;
const int colortex12Format = RGBA32F;
const int colortex14Format = RGBA32F;
*/
// 4b.6: colortex8 = (cameraPosition, 1): a portal world's terrain is drawn with that world's uniforms.
// Fallback PBR textures without a PBR resource pack: colortex11 = normals (expected 127,127,255,255 / 255),
// colortex12 = specular (expected 0,0,0,0).
// IP.1: colortex14 = (mc_Entity.y, at_midBlock.w, feature flags seen, 1).
varying vec4 irisFeatures;
uniform sampler2D normals;
uniform sampler2D specular;
uniform vec3 cameraPosition;
uniform mat4 shadowModelView;
uniform mat4 shadowProjection;
uniform sampler2D shadowtex0;
uniform sampler2DShadow shadowtex1;
varying vec3 playerPos;
uniform sampler2D gtexture;
uniform sampler2D lightmap;
uniform int renderStage;
varying vec2 texcoord;
varying vec2 lmcoord;
varying vec4 glcolor;
varying float blockId;
varying float vertexOk;

/* RENDERTARGETS: 0,5,7,8,11,12,14 */
void main() {
    vec4 color = glcolor;
    color *= texture2D(gtexture, texcoord);
    color.rgb *= texture2D(lightmap, lmcoord).rgb;
    if (color.a < 0.1) discard;
    gl_FragData[0] = color;
    gl_FragData[1] = vec4(float(renderStage), 1.0, blockId, vertexOk);
    vec4 clip = shadowProjection * (shadowModelView * vec4(playerPos, 1.0));
    vec3 s = clip.xyz / clip.w * 0.5 + 0.5;
    float inside = all(greaterThan(s, vec3(0.0))) && all(lessThan(s, vec3(1.0))) ? 1.0 : 0.0;
    // One exact texel (the map is 1024 wide): filtered, a block's edge averages its top with the ground beside it,
    // which reads as translucent terrain above.
    s.xy = (floor(s.xy * 1024.0) + 0.5) / 1024.0;
    float d0 = texture2D(shadowtex0, s.xy).r;
    float translucentAbove = shadow2D(shadowtex1, vec3(s.xy, d0 + 0.002)).r;
    gl_FragData[2] = vec4((s.z - d0) * 255.95, translucentAbove, inside, 1.0);
    gl_FragData[3] = vec4(cameraPosition, 1.0);
    gl_FragData[4] = texture2D(normals, texcoord);
    gl_FragData[5] = texture2D(specular, texcoord);
    gl_FragData[6] = irisFeatures;
}
