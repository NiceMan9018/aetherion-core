package com.NiceMan9018.AetherionCore.aetherion_core.material;

import java.util.Arrays;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;

/**
 * BlockState → shader material id and render layer override, read while meshing. One array read
 * per block, no hashing. Filled from a shader pack's {@code block.properties} while it draws the
 * world (Phase 4b.5b/c); otherwise every state maps to 0 and keeps its own layer. Both arrays are
 * swapped as one reference, so a mesh worker always sees one complete table.
 */
public final class MaterialTable {
    private record Tables(int[] ids, byte[] layers, int hash) {
        Tables(int[] ids, byte[] layers) {
            this(ids, layers, Arrays.hashCode(ids) * 31 + Arrays.hashCode(layers));
        }
    }

    private static volatile Tables tables = new Tables(new int[0], new byte[0]);

    private MaterialTable() {
    }

    public static int idOf(BlockState state) {
        int[] table = tables.ids;
        int index = Block.BLOCK_STATE_REGISTRY.getId(state);
        return index >= 0 && index < table.length ? table[index] : 0;
    }

    /** The pack's {@code layer.*} override for a state: a {@code TerrainLayer} ordinal, or -1 for none. */
    public static int layerOf(BlockState state) {
        byte[] layers = tables.layers;
        int index = Block.BLOCK_STATE_REGISTRY.getId(state);
        return index >= 0 && index < layers.length ? layers[index] : -1;
    }

    /** Installs new tables, indexed by {@code Block.BLOCK_STATE_REGISTRY} id. Meshes must then be rebuilt. */
    public static void install(int[] ids, byte[] layers) {
        Tables now = tables;
        if (!Arrays.equals(now.ids, ids) || !Arrays.equals(now.layers, layers)) {
            tables = new Tables(ids.clone(), layers.clone());
        }
    }

    /** Changes when a mesh built now would carry other ids or layers. */
    public static int fingerprint() {
        return tables.hash;
    }

    /** Whether the installed ids are these. */
    public static boolean hasIds(int[] ids) {
        return Arrays.equals(tables.ids, ids);
    }

    public static void install(int[] ids) {
        install(ids, new byte[0]);
    }
}
