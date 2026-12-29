package com.NiceMan9018.AetherionCore.aetherion_core.material;

import com.mojang.blaze3d.platform.NativeImage;
import java.util.function.IntBinaryOperator;
import net.minecraft.client.renderer.texture.SpriteContents;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;

/**
 * Whether a block texture has no see-through pixel in any frame, noted when it is loaded. Its quads in
 * the cutout layers can go to the solid layer, which is drawn without {@code discard}: only then can the
 * GPU skip hidden pixels before shading them. Implemented on {@link SpriteContents} by a mixin.
 */
public interface OpaqueSprite {
    boolean aetherion$opaque();

    static boolean isOpaque(TextureAtlasSprite sprite) {
        SpriteContents contents = sprite.contents();
        // Subclasses may draw their own frames, which the loaded image says nothing about.
        return contents.getClass() == SpriteContents.class && ((OpaqueSprite) contents).aetherion$opaque();
    }

    static boolean scan(NativeImage image) {
        return scan(image.getWidth(), image.getHeight(), image::getPixelRGBA);
    }

    static boolean scan(int width, int height, IntBinaryOperator pixel) {
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                if (pixel.applyAsInt(x, y) >>> 24 != 255) {
                    return false;
                }
            }
        }
        return true;
    }

    /** Whether a quad's texture coordinates stay on its own sprite, not on a neighbour in the atlas. */
    static boolean within(TextureAtlasSprite sprite, int[] vertices) {
        int stride = vertices.length / 4;
        for (int i = 0; i < 4; i++) {
            float u = Float.intBitsToFloat(vertices[i * stride + 4]);
            float v = Float.intBitsToFloat(vertices[i * stride + 5]);
            if (!(u >= sprite.getU0() && u <= sprite.getU1() && v >= sprite.getV0() && v <= sprite.getV1())) {
                return false;
            }
        }
        return true;
    }
}
