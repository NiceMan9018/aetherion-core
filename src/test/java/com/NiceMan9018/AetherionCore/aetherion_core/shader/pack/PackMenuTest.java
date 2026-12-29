package com.NiceMan9018.AetherionCore.aetherion_core.shader.pack;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class PackMenuTest {
    private static final String GLSL = """
            #define SHADOWS
            //#define BLOOM
            #define QUALITY 2 // [1 2 3]
            #define HIDDEN 0 // [0 1]
            const float shadowDistance = 128.0; // [64.0 128.0 192.0]
            #ifdef SHADOWS
            #endif
            #ifdef BLOOM
            #endif
            """;

    private static final String PROPERTIES = """
            screen=<profile> <empty> [GRAPHICS] SHADOWS
            screen.GRAPHICS=QUALITY [DEEP] shadowDistance [MISSING] UNKNOWN_OPTION
            screen.DEEP=*
            screen.UNREACHED=BLOOM
            sliders=shadowDistance
            profile.LOW=!SHADOWS QUALITY=1 shadowDistance=64 program.composite1.enabled=false
            profile.HIGH=profile.LOW SHADOWS QUALITY:3 shadowDistance:192.0
            profile.BAD=QUALITY=9
            """;

    private static PackOptions options() {
        Map<String, String> files = new LinkedHashMap<>();
        files.put("shaders/lib/settings.glsl", GLSL);
        return PackOptions.discover(files, w -> {
        });
    }

    private static PackMenu menu(PackOptions options, List<String> warnings) {
        PackProperties properties = PackProperties.parse(PROPERTIES, Map.of(), warnings::add);
        return PackMenu.parse(properties, options, warnings::add);
    }

    @Test
    void screensLinksAndTheRest() {
        List<String> warnings = new ArrayList<>();
        PackMenu menu = menu(options(), warnings);
        assertEquals(List.of(PackMenu.MAIN, "GRAPHICS", "DEEP"), List.copyOf(menu.screens().keySet()),
                "reachable screens in link order; UNREACHED is not offered");
        assertEquals(List.of(new PackMenu.ProfileItem(), new PackMenu.Empty(), new PackMenu.Link("GRAPHICS"),
                new PackMenu.OptionItem("SHADOWS")), menu.screens().get(PackMenu.MAIN));
        assertEquals(List.of(new PackMenu.OptionItem("QUALITY"), new PackMenu.Link("DEEP"),
                new PackMenu.OptionItem("shadowDistance")), menu.screens().get("GRAPHICS"), "unknown names skipped");
        // '*' = every option no screen names (UNREACHED is not a reachable screen, but it still names BLOOM).
        assertEquals(List.of(new PackMenu.OptionItem("HIDDEN")), menu.screens().get("DEEP"));
        assertTrue(menu.isSlider("shadowDistance"));
        assertFalse(menu.isSlider("QUALITY"));
        assertTrue(warnings.stream().anyMatch(w -> w.contains("MISSING")), warnings.toString());
    }

    @Test
    void profilesInFileOrderWithIncludesAndNumbers() {
        List<String> warnings = new ArrayList<>();
        PackOptions options = options();
        PackMenu menu = menu(options, warnings);
        assertEquals(List.of("LOW", "HIGH", "BAD"), List.copyOf(menu.profiles().keySet()));
        assertEquals(Map.of("SHADOWS", "false", "QUALITY", "1", "shadowDistance", "64.0"), menu.profiles().get("LOW"),
                "64 matches the listed 64.0; program.* ignored");
        assertEquals(Map.of("SHADOWS", "true", "QUALITY", "3", "shadowDistance", "192.0"), menu.profiles().get("HIGH"),
                "included profile first, its own values over it");
        assertEquals(Map.of(), menu.profiles().get("BAD"));
        assertTrue(warnings.stream().anyMatch(w -> w.contains("profile.BAD")), warnings.toString());

        assertNull(menu.currentProfile(options), "defaults match no profile: Custom");
        menu.profiles().get("HIGH").forEach(options::set);
        assertEquals("HIGH", menu.currentProfile(options));
        options.set("QUALITY", "2");
        assertNull(menu.currentProfile(options));
    }

    @Test
    void withoutAScreenEveryOptionIsListed() {
        PackProperties properties = PackProperties.parse("profile.A=QUALITY=1\n", Map.of(), w -> {
        });
        PackMenu menu = PackMenu.parse(properties, options(), w -> {
        });
        List<PackMenu.Item> main = menu.screens().get(PackMenu.MAIN);
        assertEquals(new PackMenu.ProfileItem(), main.get(0));
        assertEquals(options().all().size() + 1, main.size());
    }

    @Test
    void langKeysAndFallbacks() {
        Map<String, String> entries = new HashMap<>();
        PackLang.parse("""
                # comment
                option.QUALITY=§eQuality
                option.QUALITY.comment=How good. 50% = half\\n
                value.QUALITY.3=§cUltra
                prefix.shadowDistance=~
                suffix.shadowDistance= blocks
                screen.GRAPHICS=Graphics
                """, entries);
        PackLang lang = new PackLang(entries);
        assertEquals("§eQuality", lang.option("QUALITY"));
        assertEquals("How good. 50% = half\\n", lang.optionComment("QUALITY"), "kept verbatim, '=' after the first is text");
        assertEquals("§cUltra", lang.value("QUALITY", "3"));
        assertEquals("2", lang.value("QUALITY", "2"));
        assertEquals("~64.0blocks", lang.value("shadowDistance", "64.0"), "leading spaces dropped, as OptiFine reads them");
        assertEquals("BLOOM", lang.option("BLOOM"));
        assertEquals("Graphics", lang.screen("GRAPHICS"));
    }
}
