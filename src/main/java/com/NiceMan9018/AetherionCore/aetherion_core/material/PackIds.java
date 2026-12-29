package com.NiceMan9018.AetherionCore.aetherion_core.material;

import com.NiceMan9018.AetherionCore.aetherion_core.gpu.vertex.TerrainFormat;
import net.minecraft.client.Minecraft;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Ids for what vanilla draws outside the terrain (Phase 4b.5c): {@code entityId} from the pack's
 * {@code entity.properties} (by entity type; {@code current_player} for the local player),
 * {@code currentRenderedItemId}/{@code heldItemId} from {@code item.properties}, and
 * {@code blockEntityId} from {@code block.properties} (the block entity's block state). -1 for
 * anything the pack does not list. Render thread.
 */
public final class PackIds {
    private static int[] items = new int[0];
    private static int[] entityTypes = new int[0];
    private static int currentPlayer = -1;

    private PackIds() {
    }

    public static void install(int[] itemIds, int[] entityTypeIds, int currentPlayerId) {
        items = itemIds;
        entityTypes = entityTypeIds;
        currentPlayer = currentPlayerId;
    }

    public static int entity(Entity entity) {
        if (currentPlayer >= 0 && entity == Minecraft.getInstance().player) {
            return currentPlayer;
        }
        int index = BuiltInRegistries.ENTITY_TYPE.getId(entity.getType());
        return index >= 0 && index < entityTypes.length ? entityTypes[index] : -1;
    }

    /** An empty stack is {@code minecraft:air}, which packs may list. */
    public static int item(ItemStack stack) {
        int index = BuiltInRegistries.ITEM.getId(stack.getItem());
        return index >= 0 && index < items.length ? items[index] : -1;
    }

    public static int blockEntity(BlockState state) {
        int id = MaterialTable.idOf(state);
        return id == TerrainFormat.NO_PACK_ID ? -1 : id;
    }
}
