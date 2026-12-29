package com.NiceMan9018.AetherionCore.aetherion_core.chunk.compile;

import com.NiceMan9018.AetherionCore.aetherion_core.chunk.graph.RenderSection;
import java.util.List;
import net.minecraft.client.renderer.chunk.RenderChunkRegion;
import net.neoforged.neoforge.client.event.AddSectionGeometryEvent;

/**
 * Everything a worker needs to mesh one section, captured on the render thread: the immutable block
 * snapshot (vanilla's {@link RenderChunkRegion}, including NeoForge's ModelData snapshot), extra
 * geometry registered through {@link AddSectionGeometryEvent}, and the camera for the first sort.
 */
public record BuildTask(
        BuildTarget target,
        RenderSection section,
        int version,
        RenderChunkRegion region,
        List<AddSectionGeometryEvent.AdditionalSectionRenderer> additionalRenderers,
        double cameraX,
        double cameraY,
        double cameraZ) {

    /** True when the section changed after this task was queued, so the work would be thrown away. */
    public boolean isStale() {
        return section.version != version || target.isClosed();
    }
}
