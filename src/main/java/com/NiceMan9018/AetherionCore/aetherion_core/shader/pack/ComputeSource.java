package com.NiceMan9018.AetherionCore.aetherion_core.shader.pack;

import javax.annotation.Nullable;

/**
 * One compute program of a pack ({@code .csh}), assembled and ready to be patched and compiled.
 * <p>
 * Where it runs is given by {@link #pass}: {@code setup} programs once when the pipeline is made,
 * {@code shadow} ones before the shadow pass, and those of a full-screen pass ({@code shadowcomp1},
 * {@code deferred}, {@code composite3}, ...) right before that pass's fragment program, also when the
 * pass has none. Names follow Iris: {@code <pass>.csh}, then {@code <pass>_a.csh} .. {@code <pass>_z.csh}
 * in order until one is missing; {@code setup}, {@code setup1} .. {@code setup99} each on their own.
 *
 * @param name             the file name without {@code .csh} ({@code shadowcomp_a})
 * @param pass             the pass it belongs to ({@code shadowcomp})
 * @param folder           where its file was found ("" = the shaders/ root)
 * @param workGroups       {@code const ivec3 workGroups}, or null
 * @param workGroupsRender {@code const vec2 workGroupsRender} (factors of the pass size), or null; when
 *                         neither is given, the pass size divided by the local size is dispatched
 */
public record ComputeSource(String name, String pass, String folder, SourceAssembler.Assembled source,
                            @Nullable int[] workGroups, @Nullable float[] workGroupsRender, ProgramDirectives directives) {
}
