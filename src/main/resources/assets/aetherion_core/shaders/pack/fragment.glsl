// What the pack's fragment shaders for geometry get besides the inputs their manifest entry asks for.

uniform sampler2D aetherion_texture; // unit 0, which every sampler has until it is given another

#ifdef VERTEX_TERRAIN
#ifdef ALPHA_TEST
const float aetherion_alphaCutoff = ALPHA_TEST;
#else
const float aetherion_alphaCutoff = -1.0;
#endif
#else
uniform float aetherion_alphaCutoff;
#endif

// The texture of what is being drawn, in sRGB; white where it has none.
vec4 drawnTexture(vec2 uv) {
#if defined(HAS_UV) || defined(VERTEX_TERRAIN)
    return texture(aetherion_texture, uv);
#else
    return vec4(1.0);
#endif
}

// Whether the game would leave this pixel out.
bool cutOut(float alpha) {
    return alpha < aetherion_alphaCutoff;
}
