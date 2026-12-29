package com.NiceMan9018.AetherionCore.aetherion_core.shader.pack;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** Phase 4b.5b: {@code block.properties} entries and their loading per dimension folder. */
class IdMappingsTest {
    @Test
    void entriesWithNamespacesAndProperties() {
        IdMappings.Entry bare = IdMappings.parseEntry(7, "short_grass");
        assertEquals("minecraft:short_grass", bare.blockId());
        assertTrue(bare.properties().isEmpty());

        IdMappings.Entry modded = IdMappings.parseEntry(7, "mymod:glow_block");
        assertEquals("mymod:glow_block", modded.blockId());

        IdMappings.Entry state = IdMappings.parseEntry(7, "tall_grass:half=lower");
        assertEquals("minecraft:tall_grass", state.blockId());
        assertEquals(Map.of("half", Set.of("lower")), state.properties());

        IdMappings.Entry both = IdMappings.parseEntry(7, "minecraft:birch_leaves:waterlogged=false:persistent=true,false");
        assertEquals("minecraft:birch_leaves", both.blockId());
        assertEquals(Map.of("waterlogged", Set.of("false"), "persistent", Set.of("true", "false")), both.properties());

        assertNull(IdMappings.parseEntry(7, "a:b:c"));
        assertNull(IdMappings.parseEntry(7, ":stone"));
    }

    @Test
    void idsSortedAndBadKeysReported() {
        List<String> warnings = new ArrayList<>();
        IdMappings mappings = IdMappings.parse(Map.of(
                "block.20", "stone",
                "block.3", "dirt grass_block",
                "block.x", "sand",
                "block.70000", "gravel",
                "layer.cutout", "glass"), warnings::add);
        assertEquals(List.of(3, 3, 20), mappings.entries().stream().map(IdMappings.Entry::id).toList());
        assertEquals("minecraft:dirt", mappings.entries().get(0).blockId());
        assertEquals(1, mappings.layers().get("cutout").size());
        assertEquals(2, warnings.size(), warnings.toString());
    }

    /** IP.6: {@code %tag} as Iris reads it. */
    @Test
    void blockTagsKeptApartInFileOrder() {
        List<String> warnings = new ArrayList<>();
        IdMappings mappings = IdMappings.parse(PackProperties.parse("""
                block.20=%logs stone
                block.3=%c:ores:lit=true dirt %minecraft:leaves
                layer.cutout=%leaves glass
                """, Map.of(), warnings::add, "block.properties").inFileOrder(), warnings::add);
        assertEquals(List.of("minecraft:logs", "c:ores", "minecraft:leaves"),
                mappings.tags().stream().map(IdMappings.Entry::blockId).toList());
        assertEquals(List.of(20, 3, 3), mappings.tags().stream().map(IdMappings.Entry::id).toList());
        assertEquals(Map.of("lit", Set.of("true")), mappings.tags().get(1).properties());
        assertEquals(List.of("minecraft:dirt", "minecraft:stone"),
                mappings.entries().stream().map(IdMappings.Entry::blockId).toList());
        // Iris has no tags in layer.* lines, nor in item.properties.
        assertEquals(1, mappings.layers().get("cutout").size());
        assertEquals(1, warnings.size(), warnings.toString());
        IdMappings items = IdMappings.parse(Map.of("item.1", "%swords diamond"), "item", warnings::add);
        assertEquals(1, items.entries().size());
        assertTrue(items.tags().isEmpty());
        assertEquals(2, warnings.size(), warnings.toString());
    }

    @Test
    void itemAndEntityFilesUseTheirOwnPrefix() {
        List<String> warnings = new ArrayList<>();
        IdMappings entities = IdMappings.parse(Map.of(
                "entity.50016", "player mannequin",
                "entity.50017", "current_player",
                "block.1", "stone"), "entity", warnings::add);
        assertEquals(List.of("minecraft:player", "minecraft:mannequin", "minecraft:current_player"),
                entities.entries().stream().map(IdMappings.Entry::blockId).toList());
        assertTrue(entities.layers().isEmpty());
        IdMappings items = IdMappings.parse(Map.of("item.40001", "diamond weather2:thing"), "item", warnings::add);
        assertEquals(2, items.entries().size());
        assertTrue(warnings.isEmpty(), warnings.toString());
    }

    @Test
    void loadedPerDimensionFolderWithPreprocessing() throws Exception {
        ShaderPack pack = ShaderPackLoaderTest.load(Map.of());
        IdMappings overworld = pack.blockMappingsFor("minecraft:overworld");
        // #if MC_VERSION >= 11300 picks the modern names; the continuation line is joined.
        assertEquals(List.of("minecraft:short_grass", "minecraft:tall_grass", "minecraft:oak_leaves",
                        "minecraft:birch_leaves", "mymod:glow_block"),
                overworld.entries().stream().map(IdMappings.Entry::blockId).toList());
        assertEquals(List.of(10005, 10005, 10009, 10009, 10009),
                overworld.entries().stream().map(IdMappings.Entry::id).toList());
        assertEquals(1, overworld.layers().get("translucent").size());

        IdMappings nether = pack.blockMappingsFor("minecraft:the_nether");
        assertEquals(1, nether.entries().size());
        assertEquals("minecraft:netherrack", nether.entries().get(0).blockId());
        assertEquals(20000, nether.entries().get(0).id());
    }
}
