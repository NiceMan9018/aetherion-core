package com.NiceMan9018.AetherionCore.aetherion_core.debug;

import java.io.IOException;

/**
 * Aetherion's self-test shader packs for other mods' self-tests (Phase 5.1). Not an API for
 * players: the packs only write check values.
 */
public final class TestPacks {
    private TestPacks() {
    }

    /**
     * Installs the gbuffers test pack into the shaderpacks folder and returns its name. Its
     * {@code gbuffers_terrain} writes (renderStage, 1, mc_Entity.x, vertex check) into colortex5 and
     * (cameraPosition, 1) into colortex8; select it with {@code ShaderPackManager.select}.
     */
    public static String installGbuffers() throws IOException {
        return PackSelfTest.installGbuffersTestPack();
    }
}
