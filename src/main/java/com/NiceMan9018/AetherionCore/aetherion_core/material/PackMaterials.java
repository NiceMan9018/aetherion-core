package com.NiceMan9018.AetherionCore.aetherion_core.material;

import com.NiceMan9018.AetherionCore.aetherion_core.gpu.vertex.TerrainFormat;
import com.NiceMan9018.AetherionCore.aetherion_core.shader.pack.IdMappings;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import javax.annotation.Nullable;
import net.minecraft.core.Holder;
import net.minecraft.core.HolderSet;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.TagKey;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.Property;

/**
 * Turns a pack's {@link IdMappings} into the {@link MaterialTable} array (Phase 4b.5b): one id
 * per block state, {@link TerrainFormat#NO_PACK_ID} (the pack sees -1) for states it does not list.
 *
 * <p>An entry with properties beats an entry without for the states it matches; otherwise the
 * lowest id wins. Block tags fill only the states no such entry covers, the first in the file
 * winning, as in Iris. Names the registry does not know (pre-1.13 names that packs keep for old versions,
 * blocks of mods not installed) are skipped and counted.
 */
public final class PackMaterials {
    private PackMaterials() {
    }

    /**
     * @param layers per state a {@code TerrainLayer} ordinal from {@code layer.*}, or -1
     */
    public record Result(int[] table, byte[] layers, int mappedStates, int unknownNames) {
    }

    /** Item and entity-type tables (indexed by registry id, -1 = not listed) and the {@code current_player} id. */
    public record OtherIds(int[] items, int[] entityTypes, int currentPlayer, int unknownNames) {
    }

    /** {@code layer.<name>} → {@code TerrainLayer} ordinal (SOLID, CUTOUT_MIPPED, CUTOUT, TRANSLUCENT). */
    private static final Map<String, Integer> LAYERS = Map.of("solid", 0, "cutout_mipped", 1, "cutout", 2, "translucent", 3);

    public static Result build(IdMappings mappings) {
        int[] table = new int[Block.BLOCK_STATE_REGISTRY.size()];
        Arrays.fill(table, TerrainFormat.NO_PACK_ID);
        // Specificity of what set each state: 0 = unset, 1 = whole block, 2 = with properties.
        byte[] rank = new byte[table.length];
        Map<ResourceLocation, List<IdMappings.Entry>> byBlock = new HashMap<>();
        int unknown = 0;
        for (IdMappings.Entry entry : mappings.entries()) {
            ResourceLocation id = ResourceLocation.tryBuild(entry.namespace(), entry.path());
            if (id == null || !BuiltInRegistries.BLOCK.containsKey(id)) {
                unknown++;
                continue;
            }
            byBlock.computeIfAbsent(id, k -> new ArrayList<>()).add(entry);
        }
        int mapped = 0;
        for (Map.Entry<ResourceLocation, List<IdMappings.Entry>> block : byBlock.entrySet()) {
            for (BlockState state : BuiltInRegistries.BLOCK.get(block.getKey()).getStateDefinition().getPossibleStates()) {
                int index = Block.BLOCK_STATE_REGISTRY.getId(state);
                if (index < 0 || index >= table.length) {
                    continue;
                }
                for (IdMappings.Entry entry : block.getValue()) {
                    byte specificity = (byte) (entry.properties().isEmpty() ? 1 : 2);
                    if (specificity <= rank[index] || !matches(state, entry.properties())) {
                        continue;
                    }
                    if (rank[index] == 0) {
                        mapped++;
                    }
                    table[index] = entry.id();
                    rank[index] = specificity;
                }
            }
        }
        for (IdMappings.Entry entry : mappings.tags()) {
            var blocks = tag(entry);
            if (blocks == null) {
                unknown++;
                continue;
            }
            for (Holder<Block> block : blocks) {
                // As in Iris, a block of the tag without a listed property ignores that property.
                Map<String, Set<String>> known = new HashMap<>(entry.properties());
                known.keySet().removeIf(name -> block.value().getStateDefinition().getProperty(name) == null);
                for (BlockState state : block.value().getStateDefinition().getPossibleStates()) {
                    int index = Block.BLOCK_STATE_REGISTRY.getId(state);
                    if (index >= 0 && index < table.length && rank[index] == 0 && matches(state, known)) {
                        table[index] = entry.id();
                        rank[index] = 1;
                        mapped++;
                    }
                }
            }
        }
        byte[] layers = new byte[table.length];
        Arrays.fill(layers, (byte) -1);
        for (Map.Entry<String, List<IdMappings.Entry>> layer : mappings.layers().entrySet()) {
            Integer ordinal = LAYERS.get(layer.getKey());
            if (ordinal == null) {
                continue;
            }
            for (IdMappings.Entry entry : layer.getValue()) {
                ResourceLocation id = ResourceLocation.tryBuild(entry.namespace(), entry.path());
                if (id == null || !BuiltInRegistries.BLOCK.containsKey(id)) {
                    continue;
                }
                for (BlockState state : BuiltInRegistries.BLOCK.get(id).getStateDefinition().getPossibleStates()) {
                    int index = Block.BLOCK_STATE_REGISTRY.getId(state);
                    if (index >= 0 && index < layers.length && matches(state, entry.properties())) {
                        layers[index] = (byte) (int) ordinal;
                    }
                }
            }
        }
        return new Result(table, layers, mapped, unknown);
    }

    /** Resolves {@code item.properties} and {@code entity.properties}; the first id listing a name wins. */
    public static OtherIds buildOthers(IdMappings items, IdMappings entities) {
        int[] itemIds = new int[BuiltInRegistries.ITEM.size()];
        int[] entityIds = new int[BuiltInRegistries.ENTITY_TYPE.size()];
        Arrays.fill(itemIds, -1);
        Arrays.fill(entityIds, -1);
        int unknown = 0;
        for (IdMappings.Entry entry : items.entries()) {
            ResourceLocation id = ResourceLocation.tryBuild(entry.namespace(), entry.path());
            if (id == null || !BuiltInRegistries.ITEM.containsKey(id)) {
                unknown++;
                continue;
            }
            int index = BuiltInRegistries.ITEM.getId(BuiltInRegistries.ITEM.get(id));
            if (index >= 0 && index < itemIds.length && itemIds[index] < 0) {
                itemIds[index] = entry.id();
            }
        }
        int currentPlayer = -1;
        for (IdMappings.Entry entry : entities.entries()) {
            if (entry.blockId().equals("minecraft:current_player")) {
                currentPlayer = currentPlayer < 0 ? entry.id() : currentPlayer;
                continue;
            }
            ResourceLocation id = ResourceLocation.tryBuild(entry.namespace(), entry.path());
            if (id == null || !BuiltInRegistries.ENTITY_TYPE.containsKey(id)) {
                unknown++;
                continue;
            }
            int index = BuiltInRegistries.ENTITY_TYPE.getId(BuiltInRegistries.ENTITY_TYPE.get(id));
            if (index >= 0 && index < entityIds.length && entityIds[index] < 0) {
                entityIds[index] = entry.id();
            }
        }
        return new OtherIds(itemIds, entityIds, currentPlayer, unknown);
    }

    /** The blocks of the tag an entry names (upper case accepted, as in Iris), or null if there is no such tag. */
    @Nullable
    private static HolderSet<Block> tag(IdMappings.Entry entry) {
        ResourceLocation id = ResourceLocation.tryBuild(entry.namespace().toLowerCase(Locale.ROOT),
                entry.path().toLowerCase(Locale.ROOT));
        return id == null ? null : BuiltInRegistries.BLOCK.getTag(TagKey.create(Registries.BLOCK, id)).orElse(null);
    }

    private static boolean matches(BlockState state, Map<String, Set<String>> properties) {
        for (Map.Entry<String, Set<String>> required : properties.entrySet()) {
            Property<?> property = state.getBlock().getStateDefinition().getProperty(required.getKey());
            if (property == null || !required.getValue().contains(valueName(state, property))) {
                return false;
            }
        }
        return true;
    }

    private static <T extends Comparable<T>> String valueName(BlockState state, Property<T> property) {
        return property.getName(state.getValue(property));
    }
}
