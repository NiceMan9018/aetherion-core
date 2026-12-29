package com.NiceMan9018.AetherionCore.aetherion_core.material;

import com.NiceMan9018.AetherionCore.aetherion_core.AetherionConfig;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.SpriteContents;

/**
 * Which animated textures anything has used since they were loaded. The others keep counting their frames
 * but are not uploaded: a large modpack has hundreds, most of them on blocks nobody has seen, and
 * mixing and uploading them all took 15 % of the render thread in ATM10 (2026-12-26).
 *
 * <p>Whatever draws a sprite asks for its place in the atlas or for the vertices of a quad that shows it, on
 * whatever thread; either marks it, for good: a mesh built once may stay on the GPU for as long as it likes.
 * Loading does the same for every sprite, so nothing is noted, or left out, until there is a world.
 * Implemented on {@link SpriteContents} by a mixin.
 */
public interface AnimatedSprites {
    /** Something draws this texture. Any thread. */
    void aetherion$use();

    /** Something draws this texture without asking for either: it is always animated. */
    void aetherion$pin();

    boolean aetherion$used();

    static boolean watching() {
        return Minecraft.getInstance().level != null;
    }

    /** Whether this texture's next frame can stay off the GPU. */
    static boolean idle(SpriteContents contents) {
        return AetherionConfig.animateUsedOnly && !((AnimatedSprites) contents).aetherion$used() && watching();
    }

    /** The frames of one animated texture, implemented on a class the game keeps to itself. */
    interface Frames {
        SpriteContents aetherion$owner();

        void aetherion$upload(int x, int y, int frame);
    }
}
