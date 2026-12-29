package com.NiceMan9018.AetherionCore.early;

import cpw.mods.jarhandling.JarContents;
import java.net.URI;
import java.net.URL;
import java.nio.file.FileSystem;
import java.nio.file.FileSystems;
import java.nio.file.Path;
import java.util.Map;
import net.neoforged.neoforgespi.ILaunchContext;
import net.neoforged.neoforgespi.locating.IDiscoveryPipeline;
import net.neoforged.neoforgespi.locating.IModFileCandidateLocator;
import net.neoforged.neoforgespi.locating.IncompatibleFileReporting;
import net.neoforged.neoforgespi.locating.ModFileDiscoveryAttributes;

/**
 * NeoForge loads a jar with early services as a service and no longer as a mod. The mod itself therefore
 * sits inside that jar, and this hands it over.
 */
public final class InnerModLocator implements IModFileCandidateLocator {
    /** Written by the {@code playerJar} task in build.gradle. */
    private static final String INNER = "/META-INF/aetherion/aetherion_core-mod.jar";

    @Override
    public void findCandidates(ILaunchContext context, IDiscoveryPipeline pipeline) {
        URL inner = InnerModLocator.class.getResource(INNER);
        if (inner == null) {
            return; // a development run: the mod comes from its class folders
        }
        try {
            Path path = Path.of(inner.toURI());
            URI nested = new URI("jij:" + path.toAbsolutePath().toUri().getRawSchemeSpecificPart()).normalize();
            FileSystem files = FileSystems.newFileSystem(nested, Map.of("packagePath", path));
            pipeline.addJarContent(JarContents.of(files.getPath("/")), ModFileDiscoveryAttributes.DEFAULT, IncompatibleFileReporting.ERROR);
        } catch (Exception e) {
            throw new IllegalStateException("Aetherion's own mod file could not be opened", e);
        }
    }

    @Override
    public String toString() {
        return "aetherion inner mod";
    }
}
