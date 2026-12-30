package com.NiceMan9018.AetherionCore.aetherion_core.compat;

import com.NiceMan9018.AetherionCore.aetherion_core.AetherionConfig;
import com.NiceMan9018.AetherionCore.aetherion_core.chunk.TerrainRenderer;
import com.NiceMan9018.AetherionCore.aetherion_core.core.GlCapabilities;
import com.NiceMan9018.AetherionCore.aetherion_core.core.MappedMemory;
import com.NiceMan9018.AetherionCore.aetherion_core.gpu.draw.DrawMethod;
import com.NiceMan9018.AetherionCore.aetherion_core.shader.ShaderPackManager;
import com.mojang.blaze3d.platform.GlUtil;
import net.minecraft.SharedConstants;
import net.minecraft.client.Minecraft;
import net.neoforged.fml.ModList;
import org.lwjgl.opengl.GL;

import java.lang.management.ManagementFactory;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;

/**
 * What a tester's computer and settings are, as text to paste into a bug report. It is only ever copied, by a click, and has
 * no player, world or server names and no file paths in it.
 */
public final class SupportReport {
    /** Mods that change what is drawn, or how fast; the others are only counted. */
    private static final List<String> RENDERING = List.of("transitional_gateways", "sodium", "embeddium", "iris", "oculus", "sodiumextra",
            "reeses_sodium_options", "entityculling", "moreculling", "immediatelyfast", "modernfix", "ferritecore", "distanthorizons",
            "flywheel", "create", "immersive_portals", "imm_ptl_core", "physicsmod", "voxy", "nvidium", "particle_core", "badoptimizations",
            "enhancedblockentities", "optimizedblockentities", "continuity", "fusion", "ctm", "sodiumdynamiclights", "dynamiclights", "c2me",
            "geckolib", "colorwheel", "veil");

    /** Where the text goes; tests take it instead of the clipboard. */
    public static Consumer<String> target = text -> Minecraft.getInstance().keyboardHandler.setClipboard(text);

    private SupportReport() {
    }

    public static void copy() {
        target.accept(text());
    }

    /** On the render thread. */
    public static String text() {
        Minecraft minecraft = Minecraft.getInstance();
        List<String> lines = new ArrayList<>();
        lines.add("Aetherion report");
        lines.add("Minecraft " + SharedConstants.getCurrentVersion().getName() + ", NeoForge " + version("neoforge")
                + ", Aetherion " + version("aetherion_core"));
        lines.add("Graphics: " + GlUtil.getRenderer() + " (" + GlUtil.getVendor() + ")");
        lines.add("Driver: " + GlUtil.getOpenGLVersion());
        lines.add("System: " + System.getProperty("os.name") + " " + System.getProperty("os.version") + " " + System.getProperty("os.arch")
                + ", Java " + System.getProperty("java.version"));
        lines.add("Processor: " + GlUtil.getCpuInfo().strip().replaceAll("\\s+", " "));
        lines.add(String.format(Locale.ROOT, "Memory: %s, %d MB for Minecraft", installedMemory(), Runtime.getRuntime().maxMemory() >> 20));
        lines.add("Mode: " + mode(GL.getCapabilities().OpenGL45));
        lines.add("Driver recognition: " + DriverProfile.status());
        String pack = ShaderPackManager.currentName();
        lines.add("Shader pack: " + (pack == null || pack.isEmpty() ? "none" : ShaderPackManager.displayName(pack)));
        lines.add(String.format(Locale.ROOT, "Render distance %d, window %dx%d%s, %d FPS", minecraft.options.getEffectiveRenderDistance(),
                minecraft.getWindow().getWidth(), minecraft.getWindow().getHeight(),
                minecraft.options.enableVsync().get() ? ", VSync on" : "", minecraft.getFps()));
        long errors = DriverMessages.errors();
        lines.add("Driver errors: " + (errors == 0L ? "none" : Long.toString(errors)));
        lines.addAll(DriverMessages.mostFrequent(3));
        List<String> mods = RENDERING.stream().filter(id -> ModList.get().isLoaded(id)).map(id -> id + " " + version(id)).toList();
        lines.add("Rendering mods: " + (mods.isEmpty() ? "none" : String.join(", ", mods)) + " (" + ModList.get().size() + " mods in all)");
        return String.join("\n", lines);
    }

    private static String mode(boolean modern) {
        TerrainRenderer terrain = TerrainRenderer.primary();
        String why = AetherionConfig.forceCompatBackend ? " (forced in the settings)"
                : !modern ? " (the graphics card has no 4.5)" : !MappedMemory.works() ? " (mapped memory failed)" : "";
        GlCapabilities.Tier tier = terrain == null ? GlCapabilities.detect() : terrain.tier();
        String text = tier == GlCapabilities.Tier.MODERN
                ? "OpenGL 4.5, " + (DrawMethod.direct() ? "direct draws" : "indirect draws") : "OpenGL 3.3" + why;
        return Minecraft.getInstance().level == null ? text + " (copied in the menu, no world open)"
                : terrain == null ? text + ", Aetherion's terrain is off" : text;
    }

    private static String installedMemory() {
        return ManagementFactory.getOperatingSystemMXBean() instanceof com.sun.management.OperatingSystemMXBean system
                ? String.format(Locale.ROOT, "%.1f GB", system.getTotalMemorySize() / (double) (1L << 30)) : "unknown";
    }

    private static String version(String mod) {
        return ModList.get().getModContainerById(mod).map(container -> container.getModInfo().getVersion().toString()).orElse("?");
    }
}
