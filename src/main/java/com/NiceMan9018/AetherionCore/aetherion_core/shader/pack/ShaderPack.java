package com.NiceMan9018.AetherionCore.aetherion_core.shader.pack;

import java.util.List;
import java.util.Map;

/**
 * A loaded shader pack: options, properties and one {@link ProgramSet} per dimension folder.
 * Everything is read into memory, so the pack's file can change or vanish afterwards.
 *
 * @param programSets folder ("" = root) → programs
 * @param dimensions  dimension id ({@code minecraft:the_nether}) → folder, from
 *                    {@code dimension.properties} or the standard folder names; "*" = any other
 * @param ids         folder → its {@code block/item/entity.properties} (Phase 4b.5b/c); a folder without
 *                    one of the files uses the root's
 * @param warnings    everything the loader tolerated but the user may want to know
 * @param textures    the images its texture directives name (read when it loaded)
 * @param images      the images it declares with {@code image.<name>} (custom images, written by its programs)
 * @param buffers     the shader storage buffers it declares with {@code bufferObject.<index>}
 */
public record ShaderPack(String name, PackEnvironment environment, PackOptions options, PackProperties properties,
                         Map<String, ProgramSet> programSets, Map<String, String> dimensions,
                         Map<String, PackIds> ids, List<String> warnings, PackMenu menu, PackLang lang,
                         PackTextures textures, PackImages images, PackBuffers buffers) {
    /** The three id files of one folder; missing ones are {@link IdMappings#EMPTY}. */
    public record PackIds(IdMappings blocks, IdMappings items, IdMappings entities) {
        public static final PackIds EMPTY = new PackIds(IdMappings.EMPTY, IdMappings.EMPTY, IdMappings.EMPTY);
    }

    /** The program set for a dimension id; the root set if no folder is mapped to it. */
    public ProgramSet programsFor(String dimensionId) {
        String folder = dimensions.get(dimensionId);
        if (folder == null) {
            folder = dimensions.getOrDefault("*", "");
        }
        ProgramSet set = programSets.get(folder);
        return set != null ? set : programSets.get("");
    }

    /** The id files for a dimension (its program set's folder; per file the root's if the folder lacks it). */
    public PackIds idsFor(String dimensionId) {
        PackIds found = ids.get(programsFor(dimensionId).folder());
        return found != null ? found : ids.getOrDefault("", PackIds.EMPTY);
    }

    /** The block ids for a dimension. */
    public IdMappings blockMappingsFor(String dimensionId) {
        return idsFor(dimensionId).blocks();
    }

    /** One line per program set, for logs and the info command. */
    public String summary() {
        StringBuilder out = new StringBuilder();
        out.append(name).append(": ").append(options.all().size()).append(" options (")
                .append(options.changedValues().size()).append(" changed), ").append(warnings.size())
                .append(" warnings");
        for (ProgramSet set : programSets.values()) {
            out.append("\n  ").append(set.folder().isEmpty() ? "<root>" : set.folder()).append(": ");
            for (ProgramNames.Stage stage : ProgramNames.Stage.values()) {
                int count = set.stage(stage).size();
                if (count > 0) {
                    out.append(stage.name().toLowerCase(java.util.Locale.ROOT)).append(' ').append(count).append("  ");
                }
            }
        }
        return out.toString().stripTrailing();
    }
}
