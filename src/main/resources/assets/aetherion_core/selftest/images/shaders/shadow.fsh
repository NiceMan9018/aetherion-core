#version 430 compatibility
/*
const int shadowMapResolution = 512;
const float shadowDistance = 32.0;
*/
uniform sampler2D gtexture;
in vec2 texcoord;

void main() {
    gl_FragData[0] = texture(gtexture, texcoord);
}
