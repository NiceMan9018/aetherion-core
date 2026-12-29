package com.NiceMan9018.AetherionCore.aetherion_core.chunk;

import javax.annotation.Nullable;
import net.minecraft.client.renderer.RenderType;

/** The five vanilla chunk render layers, with their alpha test. */
public enum TerrainLayer {
    SOLID(0.0F, false),
    /** Vanilla tests at 0.5; 0.1 goes with {@code SpriteMipmaps} (B21). */
    CUTOUT_MIPPED(0.1F, false),
    CUTOUT(0.1F, false),
    TRANSLUCENT(0.0F, true),
    TRIPWIRE(0.1F, false);

    public static final TerrainLayer[] VALUES = values();
    public static final int COUNT = VALUES.length;

    /** Fragments with alpha below this are discarded; 0 means no alpha test. */
    public final float alphaCutoff;
    /** Quads are sorted back to front, so the layer is one face group. */
    public final boolean sorted;

    TerrainLayer(float alphaCutoff, boolean sorted) {
        this.alphaCutoff = alphaCutoff;
        this.sorted = sorted;
    }

    /** Vanilla's core shader for this layer (shader packs route by it). */
    public String vanillaShader() {
        return switch (this) {
            case SOLID -> "rendertype_solid";
            case CUTOUT_MIPPED -> "rendertype_cutout_mipped";
            case CUTOUT -> "rendertype_cutout";
            case TRANSLUCENT -> "rendertype_translucent";
            case TRIPWIRE -> "rendertype_tripwire";
        };
    }

    public RenderType renderType() {
        return switch (this) {
            case SOLID -> RenderType.solid();
            case CUTOUT_MIPPED -> RenderType.cutoutMipped();
            case CUTOUT -> RenderType.cutout();
            case TRANSLUCENT -> RenderType.translucent();
            case TRIPWIRE -> RenderType.tripwire();
        };
    }

    /**
     * The render state this layer is drawn with under a shader pack: cutout blocks (grass, flowers) with
     * the mipmapped atlas, as Iris draws both cutout layers in one pass (B21). Without a pack they are
     * sampled without mipmaps, as in vanilla.
     */
    public static RenderType packState(RenderType type) {
        return type == RenderType.cutout() ? RenderType.cutoutMipped() : type;
    }

    @Nullable
    public static TerrainLayer of(RenderType type) {
        if (type == RenderType.solid()) {
            return SOLID;
        }
        if (type == RenderType.cutoutMipped()) {
            return CUTOUT_MIPPED;
        }
        if (type == RenderType.cutout()) {
            return CUTOUT;
        }
        if (type == RenderType.translucent()) {
            return TRANSLUCENT;
        }
        if (type == RenderType.tripwire()) {
            return TRIPWIRE;
        }
        return null;
    }
}
