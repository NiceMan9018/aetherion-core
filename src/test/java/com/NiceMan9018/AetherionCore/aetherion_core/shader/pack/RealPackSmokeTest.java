package com.NiceMan9018.AetherionCore.aetherion_core.shader.pack;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/**
 * Loads every pack in {@code -PpacksDir=...} (skipped when not given). Real packs are not committed;
 * this checks the loader against what players actually install.
 */
class RealPackSmokeTest {
    @Test
    void loadsRealPacks() throws Exception {
        String dir = System.getProperty("aetherion.packsDir", "");
        assumeTrue(!dir.isBlank(), "no -PpacksDir given");
        PackEnvironment env = PackEnvironment.standard(12101, 460, 460, "Windows 11", "NVIDIA Corporation",
                "NVIDIA GeForce RTX 4050 Laptop GPU/PCIe/SSE2");
        List<Path> packs;
        try (Stream<Path> entries = Files.list(Path.of(dir))) {
            packs = entries.filter(ShaderPackSource::looksLikePack)
                    .filter(p -> !p.getFileName().toString().startsWith("aetherion-selftest")).sorted().toList();
        }
        assumeTrue(!packs.isEmpty(), "no packs in " + dir);
        int withImagesAndComputes = 0;
        for (Path path : packs) {
            long start = System.nanoTime();
            ShaderPack pack = ShaderPackLoader.load(path, env, Map.of());
            long ms = (System.nanoTime() - start) / 1_000_000;
            System.out.println("=== " + pack.summary().replace("\n", "\n    ") + "\n    loaded in " + ms + " ms");
            pack.warnings().stream().limit(8).forEach(w -> System.out.println("    warning: " + w));
            ProgramSet overworld = pack.programsFor("minecraft:overworld");
            assertNotNull(overworld.resolve("gbuffers_terrain"), pack.name() + " has no terrain program");
            assertFalse(overworld.stage(ProgramNames.Stage.COMPOSITE).isEmpty()
                    && overworld.get("final") == null, pack.name() + " has no full-screen passes");
            ProgramSource terrain = overworld.resolve("gbuffers_terrain");
            int[] targets = terrain.directives().renderTargets();
            System.out.println("    gbuffers_terrain targets " + (targets == null ? "default" : java.util.Arrays.toString(targets))
                    + ", " + terrain.fragment().files().size() + " files");
            // Phase 6.1: the pack's settings menu.
            PackMenu menu = pack.menu();
            long optionRows = menu.screens().values().stream().flatMap(java.util.List::stream)
                    .filter(item -> item instanceof PackMenu.OptionItem).count();
            System.out.println("    menu: " + menu.screens().size() + " screens, " + optionRows + " option rows of "
                    + pack.options().all().size() + " options, profiles " + menu.profiles().keySet()
                    + " (current " + menu.currentProfile(pack.options()) + "), sliders "
                    + pack.options().all().keySet().stream().filter(menu::isSlider).count());
            assertFalse(menu.screens().get(PackMenu.MAIN).isEmpty(), pack.name() + ": empty main screen");
            describeComputes(pack);
            // Custom images: the packs' voxel lighting is off by default; switch it on where the pack has it.
            Map<String, String> lit = new java.util.HashMap<>();
            if (pack.options().all().containsKey("COLORED_LIGHTING")) {
                lit.put("COLORED_LIGHTING", "128");
            }
            if (pack.options().all().containsKey("LPV_ENABLED")) {
                lit.put("LPV_ENABLED", "true");
            }
            if (!lit.isEmpty()) {
                ShaderPack on = ShaderPackLoader.load(path, env, lit);
                System.out.println("    with " + lit + ":");
                describeComputes(on);
                if (!on.images().isEmpty() && !on.programsFor("minecraft:overworld").computes().isEmpty()) {
                    withImagesAndComputes++;
                }
            }
        }
        // Complementary (COLORED_LIGHTING) and Bliss (LPV_ENABLED) both do; packs derived from them may not.
        if (packs.stream().anyMatch(p -> p.getFileName().toString().matches("(?i).*(complementary|bliss).*"))) {
            assertTrue(withImagesAndComputes > 0, "no pack declared images and compute programs with its lighting on");
        }
    }

    private static void describeComputes(ShaderPack pack) {
        for (PackImages.Image image : pack.images().all()) {
            System.out.println("    image " + image.name() + " (" + image.sampler() + ") " + image.internalFormat() + " "
                    + image.dimensions() + "D " + image.width() + "x" + image.height() + "x" + image.depth()
                    + (image.clear() ? " cleared" : ""));
        }
        pack.programsFor("minecraft:overworld").computes().forEach((pass, list) -> System.out.println("    compute " + pass
                + ": " + list.stream().map(c -> c.name() + (c.workGroups() != null
                ? java.util.Arrays.toString(c.workGroups()) : c.workGroupsRender() != null
                ? java.util.Arrays.toString(c.workGroupsRender()) : "")).toList()));
    }
}
