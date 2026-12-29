package com.NiceMan9018.AetherionCore.aetherion_core.gpu.vertex;

import org.lwjgl.opengl.GL11C;
import org.lwjgl.opengl.GL20C;
import org.lwjgl.opengl.GL30C;

/**
 * The compact terrain vertex, 20 bytes:
 * <pre>
 *  0  position   3 x u16   region-local, (blocks + 32) * 256: covers [-32, 224) at 1/256 block
 *  6  material   u16       shader material id (MaterialTable); for packs in Aetherion's own format bits 0-7 the id,
 *                          8-11 the block's light, 12-15 the vertex's height in its block
 *  8  color      4 x u8    RGBA, vanilla shade and ambient occlusion already applied
 * 12  uv         2 x u16   normalized atlas coordinates
 * 16  light      2 x u8    block, sky (vanilla lightmap coordinates, 0..240)
 * 18  flags      u16       bits 0-2: face group (0 = unassigned, 1 + Direction ordinal),
 *                          bit 3: fluid (packs read it as mc_Entity.y = 1, as with Iris)
 * </pre>
 *
 * <p>The extended vertex (36 bytes, Phase 4b.5b: the player's world while a shader pack draws it) adds
 * what packs read per vertex:
 * <pre>
 * 20  normal     3 x s8 + pad   unit normal of the quad (normalized)
 * 24  tangent    4 x s8         at_tangent: xyz along +u in the quad's plane, w = handedness
 * 28  midTex     2 x u16        mc_midTexCoord: centre of the quad's UVs (normalized)
 * 32  midBlock   3 x s8 + u8    at_midBlock: offset to the block centre in 1/64 block, w = light emission
 * </pre>
 * Packs read the material through {@code mc_Entity}, decoded from the u16 at offset 6 (65535 = -1).
 * Positions are relative to the 128 x 64 x 128 block region the section belongs to, so one draw call
 * covers every section of a region with a single offset uniform, on both backend tiers.
 */
public final class TerrainFormat {
    public static final int STRIDE = 20;
    public static final int QUAD_BYTES = STRIDE * 4;
    public static final int EXTENDED_STRIDE = 36;
    /** Material value packs see as {@code mc_Entity.x = -1}: a block their block.properties does not list. */
    public static final int NO_PACK_ID = 0xFFFF;
    /** Flags bit: the quad is a fluid surface ({@code mc_Entity.y} = 1). */
    public static final int FLAG_FLUID = 1 << 3;
    /** Attribute locations of the extended part; the pack-format names come from the GLSL patcher. */
    public static final int NORMAL_LOCATION = 6;
    public static final int MID_TEX_LOCATION = 11;
    public static final int TANGENT_LOCATION = 12;
    public static final int MID_BLOCK_LOCATION = 13;
    public static final float POSITION_BIAS = 32.0F;
    public static final float POSITION_SCALE = 256.0F;

    public static final int REGION_WIDTH_SECTIONS = 8;
    public static final int REGION_HEIGHT_SECTIONS = 4;

    private TerrainFormat() {
    }

    public static int encodePosition(float regionLocal) {
        int value = (int) ((regionLocal + POSITION_BIAS) * POSITION_SCALE + 0.5F);
        return value < 0 ? 0 : Math.min(value, 0xFFFF);
    }

    public static float decodePosition(int encoded) {
        return encoded / POSITION_SCALE - POSITION_BIAS;
    }

    /**
     * A unit normal in bits 4 to 15 of the flags, for quads that face no single direction: two numbers of the
     * octahedral mapping in steps of 1/31, so directions along the axes are exact.
     */
    public static int encodeNormal(float x, float y, float z) {
        float sum = Math.abs(x) + Math.abs(y) + Math.abs(z);
        float u = x / sum;
        float v = y / sum;
        if (z < 0.0F) {
            float folded = (1.0F - Math.abs(v)) * (u >= 0.0F ? 1.0F : -1.0F);
            v = (1.0F - Math.abs(u)) * (v >= 0.0F ? 1.0F : -1.0F);
            u = folded;
        }
        return Math.round((u + 1.0F) * 31.0F) << 4 | Math.round((v + 1.0F) * 31.0F) << 10;
    }

    /** Where a vertex is in its block, 0 at the bottom, 1 at the top, in bits 12 to 15 of the material. */
    public static int encodeHeight(float inBlock) {
        return Math.round(Math.max(0.0F, Math.min(1.0F, inBlock)) * 15.0F) << 12;
    }

    public static int encodeUv(float uv) {
        int value = (int) (uv * 65535.0F + 0.5F);
        return value < 0 ? 0 : Math.min(value, 0xFFFF);
    }

    public static int stride(boolean extended) {
        return extended ? EXTENDED_STRIDE : STRIDE;
    }

    /** Describes the layout to the currently bound vertex array, reading from the bound GL_ARRAY_BUFFER. */
    public static void describeAttributes(boolean extended) {
        int stride = stride(extended);
        GL20C.glEnableVertexAttribArray(0);
        GL30C.glVertexAttribIPointer(0, 3, GL11C.GL_UNSIGNED_SHORT, stride, 0L);
        GL20C.glEnableVertexAttribArray(1);
        GL30C.glVertexAttribIPointer(1, 1, GL11C.GL_UNSIGNED_SHORT, stride, 6L);
        GL20C.glEnableVertexAttribArray(2);
        GL20C.glVertexAttribPointer(2, 4, GL11C.GL_UNSIGNED_BYTE, true, stride, 8L);
        GL20C.glEnableVertexAttribArray(3);
        GL20C.glVertexAttribPointer(3, 2, GL11C.GL_UNSIGNED_SHORT, true, stride, 12L);
        GL20C.glEnableVertexAttribArray(4);
        GL30C.glVertexAttribIPointer(4, 2, GL11C.GL_UNSIGNED_BYTE, stride, 16L);
        GL20C.glEnableVertexAttribArray(5);
        GL30C.glVertexAttribIPointer(5, 1, GL11C.GL_UNSIGNED_SHORT, stride, 18L);
        if (extended) {
            GL20C.glEnableVertexAttribArray(NORMAL_LOCATION);
            GL20C.glVertexAttribPointer(NORMAL_LOCATION, 3, GL11C.GL_BYTE, true, stride, 20L);
            GL20C.glEnableVertexAttribArray(TANGENT_LOCATION);
            GL20C.glVertexAttribPointer(TANGENT_LOCATION, 4, GL11C.GL_BYTE, true, stride, 24L);
            GL20C.glEnableVertexAttribArray(MID_TEX_LOCATION);
            GL20C.glVertexAttribPointer(MID_TEX_LOCATION, 2, GL11C.GL_UNSIGNED_SHORT, true, stride, 28L);
            GL20C.glEnableVertexAttribArray(MID_BLOCK_LOCATION);
            GL20C.glVertexAttribPointer(MID_BLOCK_LOCATION, 4, GL11C.GL_BYTE, false, stride, 32L);
        }
    }
}
