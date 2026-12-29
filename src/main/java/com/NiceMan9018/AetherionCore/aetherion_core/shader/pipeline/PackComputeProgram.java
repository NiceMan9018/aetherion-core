package com.NiceMan9018.AetherionCore.aetherion_core.shader.pipeline;

import com.NiceMan9018.AetherionCore.aetherion_core.shader.glsl.GlslPatcher;
import com.NiceMan9018.AetherionCore.aetherion_core.shader.pack.ComputeSource;
import com.NiceMan9018.AetherionCore.aetherion_core.shader.target.PackTargets;
import com.NiceMan9018.AetherionCore.aetherion_core.shader.target.ShadowTargets;
import com.NiceMan9018.AetherionCore.aetherion_core.shader.uniform.CustomUniforms;
import com.NiceMan9018.AetherionCore.aetherion_core.shader.uniform.UniformValues;
import com.mojang.blaze3d.platform.GlStateManager;
import java.util.Map;
import javax.annotation.Nullable;
import org.lwjgl.opengl.GL20C;
import org.lwjgl.opengl.GL42C;
import org.lwjgl.opengl.GL43C;
import org.lwjgl.system.MemoryStack;

/**
 * One linked compute program of a pack ({@link ComputeSource}). Its samplers, images and uniforms
 * are found by name like a full-screen pass's ({@link ProgramBindings}). The work groups dispatched
 * are the program's {@code workGroups}, or {@code workGroupsRender} times the pass size divided by
 * the local size, or the pass size divided by the local size (as in Iris). Render thread only.
 */
final class PackComputeProgram implements AutoCloseable {
    /**
     * What a dispatch's writes must be visible to before anything reads them: image loads, texture
     * fetches (the images' samplers) and shader storage. Issued before every dispatch, as Iris does,
     * and after the last one of a pass ({@link #barrier}), before the draws that sample the images.
     */
    static final int BARRIERS = GL42C.GL_SHADER_IMAGE_ACCESS_BARRIER_BIT | GL42C.GL_TEXTURE_FETCH_BARRIER_BIT
            | GL43C.GL_SHADER_STORAGE_BARRIER_BIT;

    final String name;
    final String pass;
    final int id;
    final ProgramBindings bindings;
    /** {@code layout(local_size_x/y/z)}. */
    final int[] localSize = new int[3];
    @Nullable
    private final int[] workGroups;
    @Nullable
    private final float[] workGroupsRender;
    /** Dispatches made (self-test). */
    int dispatches;

    /**
     * @param stage the texture stage for the program's {@code texture.<stage>.*} samplers
     * @param written colour targets earlier passes of the stage wrote (TargetSettings.writtenBefore)
     * @throws IllegalStateException with a readable message (file and line) when compiling or linking fails
     */
    PackComputeProgram(ComputeSource source, int maxGlslVersion, Map<String, String> defines,
                       @Nullable CustomUniforms custom, @Nullable PackTextureSet textures, String stage,
                java.util.Set<Integer> written) {
        name = source.name();
        pass = source.pass();
        workGroups = source.workGroups();
        workGroupsRender = source.workGroupsRender();
        String file = name + ".csh";
        ProgramWarmup.Key key = warmKey(source, maxGlslVersion, defines);
        int ready = ProgramWarmup.take(key);
        id = ready != 0 ? ready : link(source, file, key.stages().get(0).text());
        try (MemoryStack stack = MemoryStack.stackPush()) {
            var size = stack.mallocInt(3);
            GL20C.glGetProgramiv(id, GL43C.GL_COMPUTE_WORK_GROUP_SIZE, size);
            for (int i = 0; i < 3; i++) {
                localSize[i] = Math.max(1, size.get(i));
            }
        }
        bindings = new ProgramBindings(id, custom, 0, false, textures, stage, written);
    }

    /** The patched source, for {@link ProgramWarmup}; any thread. */
    static ProgramWarmup.Key warmKey(ComputeSource source, int maxGlslVersion, Map<String, String> defines) {
        return ProgramWarmup.text(java.util.List.of("compute", source.source().text()), () -> new ProgramWarmup.Key(
                java.util.List.of(new ProgramWarmup.Stage(GL43C.GL_COMPUTE_SHADER, GlslPatcher.patch(source.source().text(),
                        GlslPatcher.Stage.COMPUTE, new GlslPatcher.Options(Math.max(430, maxGlslVersion), 0, defines)).source())),
                java.util.List.of()));
    }

    private static int link(ComputeSource source, String file, String text) {
        int shader = GL20C.glCreateShader(GL43C.GL_COMPUTE_SHADER);
        GL20C.glShaderSource(shader, text);
        GL20C.glCompileShader(shader);
        if (GL20C.glGetShaderi(shader, GL20C.GL_COMPILE_STATUS) == 0) {
            String log = GL20C.glGetShaderInfoLog(shader);
            GL20C.glDeleteShader(shader);
            throw new IllegalStateException(file + " failed to compile:\n" + PackProgram.mapLog(log, source.source().files()));
        }
        int id = GL20C.glCreateProgram();
        GL20C.glAttachShader(id, shader);
        GL20C.glLinkProgram(id);
        GL20C.glDetachShader(id, shader);
        GL20C.glDeleteShader(shader);
        if (GL20C.glGetProgrami(id, GL20C.GL_LINK_STATUS) == 0) {
            String log = GL20C.glGetProgramInfoLog(id);
            GL20C.glDeleteProgram(id);
            throw new IllegalStateException(file + " failed to link: " + log.strip());
        }
        return id;
    }

    /** Work groups for a pass of {@code width} x {@code height}. */
    int[] groups(int width, int height) {
        if (workGroups != null) {
            return new int[]{Math.max(0, workGroups[0]), Math.max(0, workGroups[1]), Math.max(0, workGroups[2])};
        }
        if (workGroupsRender != null) {
            return new int[]{ceilDiv((int) Math.ceil(width * workGroupsRender[0]), localSize[0]),
                    ceilDiv((int) Math.ceil(height * workGroupsRender[1]), localSize[1]), 1};
        }
        return new int[]{ceilDiv(width, localSize[0]), ceilDiv(height, localSize[1]), 1};
    }

    private static int ceilDiv(int value, int divisor) {
        return (value + divisor - 1) / divisor;
    }

    /**
     * Uses the program, binds what it reads and dispatches it for a pass of the given size.
     *
     * @param width  the pass size: the screen, or the shadow map for {@code shadow}/{@code shadowcomp} programs
     */
    void dispatch(PackTargets targets, DefaultTextures defaults, @Nullable ShadowTargets shadow, UniformValues values,
                  @Nullable CustomUniforms custom, int width, int height) {
        GlStateManager._glUseProgram(id);
        values.viewWidth = targets.width();
        values.viewHeight = targets.height();
        bindings.bind(targets, defaults, shadow, values, custom, 0, 0);
        int[] groups = groups(width, height);
        GL42C.glMemoryBarrier(BARRIERS);
        if (groups[0] > 0 && groups[1] > 0 && groups[2] > 0) {
            GL43C.glDispatchCompute(groups[0], groups[1], groups[2]);
            dispatches++;
        }
        bindings.releaseSamplers();
    }

    /** After the last dispatch of a pass: its writes are visible to the draws and passes after it. */
    static void barrier() {
        GL42C.glMemoryBarrier(BARRIERS);
    }

    @Override
    public void close() {
        GL20C.glDeleteProgram(id);
    }
}
