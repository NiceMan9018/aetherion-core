package com.NiceMan9018.AetherionCore.aetherion_core.shader.pack;

import javax.annotation.Nullable;

/**
 * One program of a pack, assembled and ready to be patched and compiled.
 *
 * @param name     e.g. {@code gbuffers_terrain}
 * @param folder   where its files were found: a dimension folder such as {@code world-1}, or "" for
 *                 the shaders/ root
 * @param geometry null when the pack has no {@code .gsh} for it
 */
public record ProgramSource(String name, String folder, SourceAssembler.Assembled vertex,
                            @Nullable SourceAssembler.Assembled geometry, SourceAssembler.Assembled fragment,
                            ProgramDirectives directives) {
    public ProgramNames.Stage stage() {
        return ProgramNames.stage(name);
    }
}
