#version 120
// Aetherion self-test (4b.5c): colortex5 = (renderStage, program marker 5, entityId, 1; 0.5 on the pig where at_tangent is wrong),
// colortex6 = (currentRenderedItemId, alphaTestRef, distance from the uv to mc_midTexCoord, the same to (0, 0) as the old constant gave): exact only with blend.gbuffers_entities.colortex6=off,
// since item entities draw with blending on.
/*
const int colortex5Format = RGBA32F;
const int colortex6Format = RGBA32F;
const int colortex11Format = RGBA32F;
const int colortex12Format = RGBA32F;
*/
// Fallback PBR textures without a PBR resource pack: colortex11 = normals (expected 127,127,255,255 / 255),
// colortex12 = specular (expected 0,0,0,0).
uniform sampler2D normals;
uniform sampler2D specular;
uniform sampler2D gtexture;
uniform sampler2D lightmap;
uniform int renderStage;
uniform int entityId;
uniform int currentRenderedItemId;
uniform float alphaTestRef;
varying vec2 texcoord;
varying vec2 lmcoord;
varying vec4 glcolor;
varying vec2 rawTexcoord;
varying vec2 midcoord;
varying vec3 rawPosition;
varying vec3 rawNormal;
varying vec4 tangent;

// at_tangent runs along +u and cross(tangent, normal) * w along +v, measured on the drawn surface.
bool tangentOk() {
    vec3 px = dFdx(rawPosition);
    vec3 py = dFdy(rawPosition);
    vec2 tx = dFdx(rawTexcoord);
    vec2 ty = dFdy(rawTexcoord);
    float side = sign(tx.x * ty.y - ty.x * tx.y);
    vec3 alongU = (px * ty.y - py * tx.y) * side;
    vec3 alongV = (py * tx.x - px * ty.x) * side;
    return dot(normalize(alongU), tangent.xyz) > 0.95
        && dot(normalize(alongV), cross(tangent.xyz, normalize(rawNormal)) * tangent.w) > 0.95;
}

/* RENDERTARGETS: 0,5,6,11,12 */
void main() {
    vec4 color = glcolor;
    color *= texture2D(gtexture, texcoord);
    color.rgb *= texture2D(lightmap, lmcoord).rgb;
    // No discard here (2026-12-18): like Complementary, this program leaves the alpha test to the loader.
    gl_FragData[0] = color;
    gl_FragData[1] = vec4(float(renderStage), 5.0, float(entityId), entityId == 50001 && !tangentOk() ? 0.5 : 1.0);
    gl_FragData[2] = vec4(float(currentRenderedItemId), alphaTestRef, distance(rawTexcoord, midcoord), length(rawTexcoord));
    gl_FragData[3] = texture2D(normals, texcoord);
    gl_FragData[4] = texture2D(specular, texcoord);
}
