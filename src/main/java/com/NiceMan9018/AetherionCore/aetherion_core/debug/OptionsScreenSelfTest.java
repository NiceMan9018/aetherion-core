package com.NiceMan9018.AetherionCore.aetherion_core.debug;

import com.NiceMan9018.AetherionCore.aetherion_core.AetherionConfig;
import com.NiceMan9018.AetherionCore.aetherion_core.chunk.TerrainRenderer;
import com.NiceMan9018.AetherionCore.aetherion_core.client.gui.options.AetherionOptionsScreen;
import com.NiceMan9018.AetherionCore.aetherion_core.compat.SupportReport;
import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.logging.LogUtils;
import java.io.File;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.BiConsumer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.neoforged.neoforge.client.event.RenderFrameEvent;
import net.neoforged.neoforge.common.NeoForge;
import org.slf4j.Logger;

/**
 * Phase 8.1: the Video Settings screen, clicked as a player would. Four tabs with each option on its
 * tab; Undo reverts pending edits (the preset's too) without touching the live values; Apply of three
 * chunk options rebuilds chunks exactly once, and of a next-frame option not at all; the dropdown closes
 * on an outside click without choosing; and the layout fits at GUI scales 2, 3 and 4, with a screenshot
 * of each saved to {@code run/screenshots/aetherion_options_gui<N>.png} (the last with the pack list open).
 * Everything changed is restored.
 */
final class OptionsScreenSelfTest {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final List<String> TABS = List.of("General", "Performance", "Shaders", "Portals");
    private static final Map<String, String> TAB_OF = Map.ofEntries(
            Map.entry("render_distance", "General"), Map.entry("simulation_distance", "General"),
            Map.entry("max_framerate", "General"), Map.entry("vsync", "General"), Map.entry("graphics", "General"),
            Map.entry("clouds", "General"), Map.entry("entity_distance", "General"),
            Map.entry("entity_culling", "Performance"), Map.entry("leaf_culling", "Performance"),
            Map.entry("sight_culling", "Performance"),
            Map.entry("decoration_culling", "Performance"),
            Map.entry("map_atlas", "Performance"),
            Map.entry("sign_text_cache", "Performance"),
            Map.entry("build_threads", "Performance"), Map.entry("compat_backend", "Performance"),
            Map.entry("laptop_preset", "Performance"),
            Map.entry("shader_pack", "Shaders"), Map.entry("shader_pack_off", "Shaders"), Map.entry("pack_settings", "Shaders"),
            Map.entry("shadow_resolution", "Shaders"), Map.entry("shader_render_scale", "Shaders"), Map.entry("shadow_distance_cap", "Shaders"),
            Map.entry("report_as_iris", "Shaders"),
            Map.entry("portal_distance_cap", "Portals"),
            Map.entry("portal_render_scale", "Portals"));
    private static final int[] SCALES = {2, 3, 4};
    private static final String[] SHOT_TABS = {"render_distance", "build_threads", "shader_pack"};

    private final BiConsumer<String, Boolean> check;
    private AetherionOptionsScreen screen;
    private int savedGuiScale;
    private boolean savedLeaf;
    private boolean savedCompat;
    private boolean savedEntityCulling;
    private int shot;
    private java.util.function.BooleanSupplier usual;
    private int shotAt;
    private static volatile String captureTo;

    OptionsScreenSelfTest(BiConsumer<String, Boolean> check) {
        this.check = check;
        NeoForge.EVENT_BUS.addListener(OptionsScreenSelfTest::onFrame);
    }

    private static void onFrame(RenderFrameEvent.Post event) {
        String file = captureTo;
        if (file != null) {
            captureTo = null;
            Minecraft minecraft = Minecraft.getInstance();
            NativeImage image = Screenshot.takeScreenshot(minecraft.getMainRenderTarget());
            try {
                File dir = new File(minecraft.gameDirectory, "screenshots");
                dir.mkdirs();
                image.writeToFile(new File(dir, file));
            } catch (java.io.IOException e) {
                LOGGER.warn("Could not save {}", file, e);
            } finally {
                image.close();
            }
        }
    }

    /** One client tick. Returns true when done. */
    boolean tick(Minecraft minecraft, int ticks) {
        if (ticks == 1) {
            savedGuiScale = minecraft.options.guiScale().get();
            savedLeaf = AetherionConfig.leafCulling;
            savedCompat = AetherionConfig.forceCompatBackend;
            savedEntityCulling = AetherionConfig.entityCulling;
            // Only Aetherion is here: no page for portals, and the preset for laptops works without it. All else is checked with the page.
            screen = new AetherionOptionsScreen(null);
            minecraft.setScreen(screen);
            boolean without = screen.tabTitles().equals(TABS.subList(0, 3)) && !screen.hasOption("portal_render_scale");
            screen.clickOption("laptop_preset");
            check.accept("options screen: no page for portals without a mod that opens some (" + screen.tabTitles() + ")",
                    without && screen.isPending("render_distance"));
            screen.clickUndo();
            usual = com.NiceMan9018.AetherionCore.aetherion_core.client.gui.options.VideoOptionPages.portalsPossible;
            com.NiceMan9018.AetherionCore.aetherion_core.client.gui.options.VideoOptionPages.portalsPossible = () -> true;
            screen = new AetherionOptionsScreen(null);
            minecraft.setScreen(screen);
            logic(minecraft);
            shot = 0;
            shotAt = 2;
            return false;
        }
        if (minecraft.screen != screen) {
            minecraft.setScreen(screen); // something closed it; keep going
        }
        if (shot < SCALES.length) {
            if (ticks == shotAt) {
                minecraft.options.guiScale().set(SCALES[shot]);
                minecraft.resizeDisplay();
                screen.clickOption(SHOT_TABS[shot]); // the tab with that option; the last opens the pack list
                List<String> problems = screen.layoutProblems();
                check.accept(String.format(Locale.ROOT, "options screen: layout fits at GUI scale %d (%dx%d)%s",
                        SCALES[shot], screen.width, screen.height, problems.isEmpty() ? "" : ": " + problems), problems.isEmpty());
            } else if (ticks == shotAt + 4) {
                captureTo = "aetherion_options_gui" + SCALES[shot] + ".png";
            } else if (ticks == shotAt + 6) {
                LOGGER.info("[Aetherion self-test] options screen screenshot aetherion_options_gui{}.png", SCALES[shot]);
                if (shot == SCALES.length - 1) {
                    check.accept("options screen: the pack list stays open across frames until clicked", screen.dropdownOpen());
                    screen.clickOutside();
                    check.accept("options screen: a click outside the dropdown closes it and chooses nothing",
                            !screen.dropdownOpen() && !screen.isPending("shader_pack"));
                }
                shot++;
                shotAt = ticks + 1;
            }
            return false;
        }
        restore(minecraft);
        return true;
    }

    private void logic(Minecraft minecraft) {
        check.accept("options screen: the sidebar has the 4 tabs " + TABS + " (" + screen.tabTitles() + ")",
                screen.tabTitles().equals(TABS));
        StringBuilder wrong = new StringBuilder();
        TAB_OF.forEach((id, tab) -> {
            String actual = screen.tabOf(id);
            if (!tab.equals(actual)) {
                wrong.append(' ').append(id).append("→").append(actual);
            }
        });
        check.accept("options screen: every option is on its tab (" + TAB_OF.size() + " checked)" + wrong, wrong.isEmpty());
        boolean hidden = !screen.hasOption("portal_shadows")
                && !screen.hasOption("portal_recursion");
        check.accept("options screen: controls not built yet are not shown", hidden);

        // The player's clipboard is left alone.
        String[] copied = new String[1];
        java.util.function.Consumer<String> clipboard = SupportReport.target;
        SupportReport.target = text -> copied[0] = text;
        boolean said = screen.clickReport();
        SupportReport.target = clipboard;
        String report = copied[0] == null ? "" : copied[0];
        LOGGER.info("[Aetherion self-test] report:\n{}", report);
        String player = minecraft.getUser().getName();
        String world = minecraft.getSingleplayerServer() == null ? player : minecraft.getSingleplayerServer().getWorldData().getLevelName();
        check.accept("options screen: Copy report copies card, driver, mode and pack",
                said && java.util.stream.Stream.of("Graphics: ", "Driver: ", "Mode: OpenGL ", "Shader pack: ", "Driver errors: ", "Aetherion ")
                        .allMatch(report::contains) && report.contains(com.mojang.blaze3d.platform.GlUtil.getRenderer()));
        check.accept("options screen: the report names no player, world or folder", !report.contains(player) && !report.contains(world)
                && !report.contains(System.getProperty("user.name")) && !report.contains(":\\") && !report.contains("/home/"));

        // Undo: pending edits, the preset's included, go away and nothing live changed.
        int renderDistance = minecraft.options.renderDistance().get();
        screen.clickOption("leaf_culling");
        screen.clickOption("entity_culling");
        screen.clickOption("laptop_preset");
        int pending = 0;
        for (String id : List.of("leaf_culling", "entity_culling", "render_distance", "simulation_distance", "clouds",
                "shadow_resolution", "shadow_distance_cap", "portal_distance_cap")) {
            pending += screen.isPending(id) ? 1 : 0;
        }
        boolean activeBefore = screen.applyActive();
        screen.clickUndo();
        check.accept(String.format(Locale.ROOT, "options screen: Undo drops pending edits (%d pending before, Apply enabled: %s)",
                pending, activeBefore), pending >= 5 && activeBefore && !screen.applyActive());
        check.accept("options screen: Undo leaves the live values alone",
                AetherionConfig.leafCulling == savedLeaf && AetherionConfig.entityCulling == savedEntityCulling
                        && minecraft.options.renderDistance().get() == renderDistance);

        // Apply: two chunk options at once rebuild once; a next-frame option rebuilds nothing.
        int before = TerrainRenderer.allChangedCalls;
        screen.clickOption("leaf_culling");
        screen.clickOption("compat_backend");
        screen.clickApply();
        int rebuilds = TerrainRenderer.allChangedCalls - before;
        boolean written = AetherionConfig.leafCulling != savedLeaf && AetherionConfig.forceCompatBackend != savedCompat;
        check.accept(String.format(Locale.ROOT, "options screen: Apply of 2 chunk options rebuilds chunks once (%d rebuilds, values written: %s)",
                rebuilds, written), rebuilds == 1 && written && !screen.applyActive());
        screen.clickOption("leaf_culling");
        screen.clickOption("compat_backend");
        screen.clickApply();
        before = TerrainRenderer.allChangedCalls;
        screen.clickOption("entity_culling");
        screen.clickApply();
        rebuilds = TerrainRenderer.allChangedCalls - before;
        check.accept(String.format(Locale.ROOT, "options screen: Apply of entity culling takes effect without a rebuild (%d rebuilds)", rebuilds),
                rebuilds == 0 && AetherionConfig.entityCulling != savedEntityCulling);
        screen.clickOption("entity_culling");
        screen.clickApply();
        check.accept("options screen: values restored through the screen",
                AetherionConfig.leafCulling == savedLeaf && AetherionConfig.forceCompatBackend == savedCompat
                        && AetherionConfig.entityCulling == savedEntityCulling);
    }

    void restore(Minecraft minecraft) {
        if (usual != null) {
            com.NiceMan9018.AetherionCore.aetherion_core.client.gui.options.VideoOptionPages.portalsPossible = usual;
        }
        captureTo = null;
        boolean rebuild = AetherionConfig.leafCulling != savedLeaf || AetherionConfig.forceCompatBackend != savedCompat;
        AetherionConfig.setLeafCulling(savedLeaf);
        AetherionConfig.setForceCompatBackend(savedCompat);
        AetherionConfig.setEntityCulling(savedEntityCulling);
        if (minecraft.options.guiScale().get() != savedGuiScale) {
            minecraft.options.guiScale().set(savedGuiScale);
            minecraft.resizeDisplay();
        }
        if (minecraft.screen != null) {
            minecraft.setScreen(null);
        }
        if (rebuild) {
            minecraft.levelRenderer.allChanged();
        }
    }
}
