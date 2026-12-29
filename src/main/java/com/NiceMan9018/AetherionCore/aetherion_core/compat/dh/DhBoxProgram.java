package com.NiceMan9018.AetherionCore.aetherion_core.compat.dh;

import com.NiceMan9018.AetherionCore.aetherion_core.shader.pipeline.PackPipelines;
import com.seibel.distanthorizons.api.interfaces.override.rendering.IDhApiGenericObjectShaderProgram;
import com.seibel.distanthorizons.api.interfaces.render.IDhApiRenderableBoxGroup;
import com.seibel.distanthorizons.api.methods.events.sharedParameterObjects.DhApiRenderParam;
import com.seibel.distanthorizons.api.objects.math.DhApiVec3d;
import com.seibel.distanthorizons.api.objects.render.DhApiRenderableBox;
import com.seibel.distanthorizons.api.objects.render.DhApiRenderableBoxGroupShading;

/**
 * The pack's {@code dh_generic} in place of DH's program for boxes (DH.6). DH's shading by face is left
 * out, as in Iris: the pack lights them. DH's way of drawing one box at a time is only for drivers without
 * instancing, on which Aetherion does not run.
 */
public final class DhBoxProgram implements IDhApiGenericObjectShaderProgram {
    @Override
    public boolean overrideThisFrame() {
        return PackPipelines.dhDrawsBoxes(false);
    }

    @Override
    public int getId() {
        return 0;
    }

    /** The pipeline owns the program. */
    @Override
    public void free() {
    }

    @Override
    public void bind(DhApiRenderParam param) {
        PackPipelines.dhBindBoxes();
    }

    @Override
    public void unbind() {
        PackPipelines.dhEndBoxes();
    }

    @Override
    public void bindVertexBuffer(int buffer) {
        PackPipelines.dhBoxCorners(buffer);
    }

    @Override
    public void fillIndirectUniformData(DhApiRenderParam param, DhApiRenderableBoxGroupShading shading,
                                        IDhApiRenderableBoxGroup group, DhApiVec3d camera) {
        DhApiVec3d origin = group.getOriginBlockPos();
        PackPipelines.dhBoxGroup(origin.x, origin.y, origin.z, camera.x, camera.y, camera.z, group.getSkyLight(), group.getBlockLight());
    }

    @Override
    public void fillSharedDirectUniformData(DhApiRenderParam param, DhApiRenderableBoxGroupShading shading,
                                            IDhApiRenderableBoxGroup group, DhApiVec3d camera) {
    }

    @Override
    public void fillDirectUniformData(DhApiRenderParam param, IDhApiRenderableBoxGroup group, DhApiRenderableBox box, DhApiVec3d camera) {
    }
}
