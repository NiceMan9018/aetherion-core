package com.NiceMan9018.AetherionCore.aetherion_core.client.gui.options;

import com.NiceMan9018.AetherionCore.aetherion_core.AetherionConfig;
import com.NiceMan9018.AetherionCore.aetherion_core.chunk.compile.MeshWorkerPool;
import com.NiceMan9018.AetherionCore.aetherion_core.shader.ShaderPackManager;
import com.mojang.blaze3d.platform.Monitor;
import com.mojang.blaze3d.platform.VideoMode;
import com.mojang.blaze3d.platform.Window;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.List;
import java.util.Optional;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.IntFunction;
import java.util.function.ToIntFunction;
import net.minecraft.Util;
import net.minecraft.client.AttackIndicatorStatus;
import net.minecraft.client.CloudStatus;
import net.minecraft.client.GraphicsStatus;
import net.minecraft.client.Minecraft;
import net.minecraft.client.OptionInstance;
import net.minecraft.client.Options;
import net.minecraft.client.ParticleStatus;
import net.minecraft.client.PrioritizeChunkUpdates;
import net.minecraft.client.renderer.GpuWarnlistManager;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.components.toasts.SystemToast;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.Items;

/** Builds the pages of the video settings screen from the vanilla options. */
public final class VideoOptionPages {
    public static final String GRAPHICS_ID = "graphics";
    public static final String SHADER_PACK_ID = "shader_pack";
    public static final String LAPTOP_PRESET_ID = "laptop_preset";

    private VideoOptionPages() {
    }

    public static List<OptionPage> build(Minecraft minecraft) {
        Options o = minecraft.options;
        GpuWarnlistManager gpu = minecraft.getGpuWarnlistManager();

        // ---------------------------------------------------------------- General
        OptionInstance<GraphicsStatus> graphicsMode = o.graphicsMode();
        OptionEntry<GraphicsStatus> graphics = OptionEntry.vanilla(GRAPHICS_ID, graphicsMode,
                new OptionControl.Cycle<>(() -> Arrays.stream(GraphicsStatus.values())
                        // Same rule as vanilla: once the player declines the GPU warning, Fabulous is hidden.
                        .filter(status -> status != GraphicsStatus.FABULOUS || !gpu.isSkippingFabulous())
                        .toList()),
                graphicsMode::set, OptionEntry.Flag.REBUILD_CHUNKS);

        List<OptionEntry<?>> essentials = List.of(
                OptionEntry.vanilla("render_distance", o.renderDistance(), intRangeSlider(o.renderDistance())),
                OptionEntry.vanilla("simulation_distance", o.simulationDistance(), intRangeSlider(o.simulationDistance())),
                OptionEntry.vanilla("max_framerate", o.framerateLimit(), slider(1, 26, p -> p * 10, v -> v / 10)),
                toggle("vsync", o.enableVsync()),
                graphics,
                cycle("clouds", o.cloudStatus(), CloudStatus.values()),
                OptionEntry.vanilla("entity_distance", o.entityDistanceScaling(),
                        slider(2, 20, p -> p / 4.0, v -> (int) Math.round(v * 4.0))));

        List<OptionEntry<?>> display = new ArrayList<>();
        display.add(toggle("fullscreen", o.fullscreen()));
        OptionEntry<Integer> resolution = fullscreenResolution(minecraft.getWindow());
        if (resolution != null) {
            display.add(resolution);
        }
        display.add(OptionEntry.vanilla("gui_scale", o.guiScale(), guiScaleSlider(o.guiScale())));
        display.add(OptionEntry.vanilla("brightness", o.gamma(), unitSlider()));
        display.add(cycle("particles", o.particles(), ParticleStatus.values()));
        display.add(toggle("smooth_lighting", o.ambientOcclusion()));
        display.add(toggle("entity_shadows", o.entityShadows()));
        display.add(OptionEntry.vanilla("mipmaps", o.mipmapLevels(), intRangeSlider(o.mipmapLevels()), OptionEntry.Flag.RELOAD_TEXTURES));
        display.add(OptionEntry.vanilla("biome_blend", o.biomeBlendRadius(), intRangeSlider(o.biomeBlendRadius())));

        List<OptionEntry<?>> interfaceGroup = List.of(
                toggle("view_bobbing", o.bobView()),
                cycle("attack_indicator", o.attackIndicator(), AttackIndicatorStatus.values()),
                toggle("autosave_indicator", o.showAutosaveIndicator()),
                OptionEntry.vanilla("menu_blur", o.menuBackgroundBlurriness(), intRangeSlider(o.menuBackgroundBlurriness())),
                OptionEntry.vanilla("distortion", o.screenEffectScale(), unitSlider()),
                OptionEntry.vanilla("fov_effects", o.fovEffectScale(), squaredUnitSlider()),
                OptionEntry.vanilla("darkness_pulsing", o.darknessEffectScale(), squaredUnitSlider()),
                OptionEntry.vanilla("glint_speed", o.glintSpeed(), unitSlider()),
                OptionEntry.vanilla("glint_strength", o.glintStrength(), unitSlider()));

        // ---------------------------------------------------------------- Performance
        List<OptionEntry<?>> performance = List.of(
                aetherionToggle("entity_culling", () -> AetherionConfig.entityCulling, AetherionConfig::setEntityCulling),
                aetherionToggle("sight_culling", () -> AetherionConfig.sightCulling, AetherionConfig::setSightCulling),
                aetherionToggle("decoration_culling", () -> AetherionConfig.decorationCulling, AetherionConfig::setDecorationCulling),
                aetherionToggle("map_atlas", () -> AetherionConfig.mapAtlas, AetherionConfig::setMapAtlas),
                aetherionToggle("sign_text_cache", () -> AetherionConfig.signTextCache, AetherionConfig::setSignTextCache),
                aetherionToggle("leaf_culling", () -> AetherionConfig.leafCulling, AetherionConfig::setLeafCulling,
                        OptionEntry.Flag.REBUILD_CHUNKS),
                aetherionToggle("animate_used_only", () -> AetherionConfig.animateUsedOnly, AetherionConfig::setAnimateUsedOnly),
                aetherionToggle("particle_occlusion_culling", () -> AetherionConfig.particleOcclusionCulling,
                        AetherionConfig::setParticleOcclusionCulling),
                aetherionToggle("tiny_particle_culling", () -> AetherionConfig.tinyParticleCulling,
                        AetherionConfig::setTinyParticleCulling),
                particleDistance(),
                particleBudget(),
                aetherionToggle("fast_particle_physics", () -> AetherionConfig.fastParticlePhysics,
                        AetherionConfig::setFastParticlePhysics),
                buildThreads(),
                backend(),
                laptopPreset());

        List<OptionEntry<?>> advanced = List.of(
                aetherionToggle("terrain_renderer", () -> AetherionConfig.terrainRenderer, AetherionConfig::setTerrainRenderer,
                        OptionEntry.Flag.REBUILD_CHUNKS),
                aetherionToggle("occlusion_culling", () -> AetherionConfig.occlusionCulling, AetherionConfig::setOcclusionCulling),
                aetherionToggle("fog_culling", () -> AetherionConfig.fogCulling, AetherionConfig::setFogCulling),
                aetherionToggle("face_culling", () -> AetherionConfig.faceCulling, AetherionConfig::setFaceCulling),
                aetherionToggle("streamed_uploads", () -> AetherionConfig.streamedUploads, AetherionConfig::setStreamedUploads),
                aetherionToggle("fast_quad_writing", () -> AetherionConfig.fastQuadWriting, AetherionConfig::setFastQuadWriting),
                aetherionToggle("batch_entities", () -> AetherionConfig.batchEntities, AetherionConfig::setBatchEntities),
                cycle("chunk_updates", o.prioritizeChunkUpdates(), PrioritizeChunkUpdates.values()));

        // ---------------------------------------------------------------- Shaders
        List<OptionEntry<?>> shaders = List.of(
                shaderPack(minecraft),
                packSettings(minecraft),
                shaderRenderScale(),
                shadowResolution(),
                shadowDistanceCap(),
                aetherionToggle("report_as_iris", () -> AetherionConfig.reportAsIris, AetherionConfig::setReportAsIris,
                        OptionEntry.Flag.RELOAD_PACK));

        List<OptionPage> pages = new java.util.ArrayList<>(List.of(
                page("general", Items.PAINTING,
                        group("essentials", essentials),
                        group("display", display),
                        group("interface", interfaceGroup)),
                page("performance", Items.CLOCK,
                        group("performance", performance),
                        group("renderer", advanced)),
                page("shaders", Items.AMETHYST_SHARD,
                        group("shader_pack", shaders),
                        group("shader_pack_files", List.of(reloadPack(minecraft), openPackFolder())))));
        // ---------------------------------------------------------------- Portals: without a mod that opens some they would do nothing
        if (portalsPossible.getAsBoolean()) {
            pages.add(page("portals", Items.ENDER_EYE,
                    group("portals", List.of(portalRenderScale(), portalDistanceCap()))));
        }
        return List.copyOf(pages);
    }

    /** Whether a mod is there that can open portals: Transitional Gateways, or any other that needs Aetherion. The self-test sets it. */
    public static java.util.function.BooleanSupplier portalsPossible = VideoOptionPages::hasModOnAetherion;

    private static boolean hasModOnAetherion() {
        return net.neoforged.fml.ModList.get().getMods().stream().anyMatch(mod -> mod.getDependencies().stream()
                .anyMatch(needed -> needed.getModId().equals(com.NiceMan9018.AetherionCore.aetherion_core.Aetherion_core.MODID)));
    }

    /**
     * 8.1: the pack list as one dropdown (Off, then the packs in the shaderpacks folder). The choice is
     * pending like every other option: Apply or Done loads the pack in the background or turns packs
     * off, and a toast reports the load. The choices keep the 6.x ids ({@code shader_pack_off},
     * {@code shader_pack:<name>}).
     */
    private static OptionEntry<String> shaderPack(Minecraft minecraft) {
        OptionControl.Dropdown<String> control = new OptionControl.Dropdown<>(() -> {
            List<String> values = new ArrayList<>();
            values.add("");
            values.addAll(ShaderPackManager.available());
            return values;
        }, name -> name.isEmpty() ? "shader_pack_off" : "shader_pack:" + name);
        Tooltip tooltip = OptionEntry.langTooltip("shader_pack");
        return new OptionEntry<>(SHADER_PACK_ID, Component.translatable("aetherion_core.option.shader_pack"), control,
                () -> AetherionConfig.shaderPack,
                name -> {
                    if (name.isEmpty()) {
                        ShaderPackManager.disable();
                    } else {
                        ShaderPackManager.select(name, message -> toast(minecraft, Component.literal(message)));
                    }
                },
                name -> name.isEmpty() ? Component.translatable("aetherion_core.option.shader_pack_off")
                        : Component.literal(ShaderPackManager.displayName(name)),
                name -> tooltip, EnumSet.of(OptionEntry.Flag.LOADS_PACK));
    }

    /** 8.2: 50..100 % in 5 % steps (slider positions 10..20). Read every frame: no reload. */
    private static OptionEntry<Integer> shaderRenderScale() {
        Tooltip tooltip = OptionEntry.langTooltip("shader_render_scale");
        return new OptionEntry<>("shader_render_scale", Component.translatable("aetherion_core.option.shader_render_scale"),
                slider(10, 20, p -> p * 5, v -> v / 5),
                () -> AetherionConfig.shaderRenderScale, AetherionConfig::setShaderRenderScale,
                value -> Component.literal(String.format(Locale.ROOT, "%.2f×", value / 100.0)),
                value -> tooltip, EnumSet.noneOf(OptionEntry.Flag.class));
    }

    private static OptionEntry<Integer> shadowResolution() {
        List<Integer> values = List.of(0, 512, 1024, 2048, 4096);
        Tooltip tooltip = OptionEntry.langTooltip("shadow_resolution");
        return new OptionEntry<>("shadow_resolution", Component.translatable("aetherion_core.option.shadow_resolution"),
                new OptionControl.Cycle<>(() -> values),
                () -> AetherionConfig.shadowResolution, AetherionConfig::setShadowResolution,
                value -> value == 0 ? Component.translatable("aetherion_core.option.pack_default")
                        : Component.literal(value + " × " + value),
                value -> tooltip, EnumSet.of(OptionEntry.Flag.RELOAD_PACK));
    }

    /** Position 1 is "Pack default" (0); 2..16 are chunks. */
    private static OptionEntry<Integer> shadowDistanceCap() {
        Tooltip tooltip = OptionEntry.langTooltip("shadow_distance_cap");
        return new OptionEntry<>("shadow_distance_cap", Component.translatable("aetherion_core.option.shadow_distance_cap"),
                slider(1, 16, p -> p < 2 ? 0 : p, v -> v == 0 ? 1 : v),
                () -> AetherionConfig.shadowDistanceCap, AetherionConfig::setShadowDistanceCap,
                value -> value == 0 ? Component.translatable("aetherion_core.option.pack_default")
                        : Component.translatable("aetherion_core.option.chunks_blocks", value, value * 16),
                value -> tooltip, EnumSet.of(OptionEntry.Flag.RELOAD_PACK));
    }

    /** Position 1 is "Off" (0); 2..32 are chunks. Read every frame: no reload. */
    /** 8.3: 50..100 % in 5 % steps (slider positions 10..20). Read every frame: no reload. */
    private static OptionEntry<Integer> portalRenderScale() {
        Tooltip tooltip = OptionEntry.langTooltip("portal_render_scale");
        return new OptionEntry<>("portal_render_scale", Component.translatable("aetherion_core.option.portal_render_scale"),
                slider(10, 20, p -> p * 5, v -> v / 5),
                () -> AetherionConfig.portalRenderScale, AetherionConfig::setPortalRenderScale,
                value -> Component.literal(String.format(Locale.ROOT, "%.2f\u00D7", value / 100.0)),
                value -> tooltip, EnumSet.noneOf(OptionEntry.Flag.class));
    }

    /** Particle culling P.2: Off, then 16 to 128 blocks. */
    static final int[] PARTICLE_DISTANCES = {0, 16, 24, 32, 48, 64, 96, 128};

    private static OptionEntry<Integer> particleDistance() {
        Tooltip tooltip = OptionEntry.langTooltip("particle_distance");
        return new OptionEntry<>("particle_distance", Component.translatable("aetherion_core.option.particle_distance"),
                slider(0, PARTICLE_DISTANCES.length - 1, p -> PARTICLE_DISTANCES[p], VideoOptionPages::particleDistanceStep),
                () -> AetherionConfig.particleDistance, AetherionConfig::setParticleDistance,
                value -> value == 0 ? CommonComponents.OPTION_OFF
                        : Component.translatable("aetherion_core.option.blocks", value),
                value -> tooltip, EnumSet.noneOf(OptionEntry.Flag.class));
    }

    /** Particle culling P.5: Off, then 1,000 to 8,000 particles a frame. */
    static final int[] PARTICLE_BUDGETS = {0, 1000, 2000, 4000, 8000};

    private static OptionEntry<Integer> particleBudget() {
        Tooltip tooltip = OptionEntry.langTooltip("particle_budget");
        return new OptionEntry<>("particle_budget", Component.translatable("aetherion_core.option.particle_budget"),
                slider(0, PARTICLE_BUDGETS.length - 1, p -> PARTICLE_BUDGETS[p], v -> stepAtOrBelow(PARTICLE_BUDGETS, v)),
                () -> AetherionConfig.particleBudget, AetherionConfig::setParticleBudget,
                value -> value == 0 ? CommonComponents.OPTION_OFF
                        : Component.translatable("aetherion_core.option.particles", String.format(Locale.ROOT, "%,d", value)),
                value -> tooltip, EnumSet.noneOf(OptionEntry.Flag.class));
    }

    /** The step for a value: the last step at or below it (a hand-edited config may be between), 0 for 0. */
    static int stepAtOrBelow(int[] steps, int value) {
        int step = 0;
        for (int i = 0; i < steps.length; i++) {
            if (steps[i] <= value) {
                step = i;
            }
        }
        return value <= 0 ? 0 : Math.max(1, step);
    }

    /** The slider step for a distance: the nearest step at or below it (a hand-edited config may be between). */
    static int particleDistanceStep(int blocks) {
        int step = 0;
        for (int i = 0; i < PARTICLE_DISTANCES.length; i++) {
            if (PARTICLE_DISTANCES[i] <= blocks) {
                step = i;
            }
        }
        return blocks <= 0 ? 0 : Math.max(1, step);
    }

    private static OptionEntry<Integer> portalDistanceCap() {
        Tooltip tooltip = OptionEntry.langTooltip("portal_distance_cap");
        return new OptionEntry<>("portal_distance_cap", Component.translatable("aetherion_core.option.portal_distance_cap"),
                slider(1, 32, p -> p < 2 ? 0 : p, v -> v == 0 ? 1 : v),
                () -> AetherionConfig.portalDistanceCap, AetherionConfig::setPortalDistanceCap,
                value -> value == 0 ? CommonComponents.OPTION_OFF
                        : Component.translatable("aetherion_core.option.chunks", value),
                value -> tooltip, EnumSet.noneOf(OptionEntry.Flag.class));
    }

    /** Auto picks OpenGL 4.5 with multi-draw indirect when the driver has it; it cannot be forced otherwise. */
    private static OptionEntry<Boolean> backend() {
        Tooltip tooltip = OptionEntry.langTooltip("compat_backend");
        boolean modern = org.lwjgl.opengl.GL.getCapabilities().OpenGL45;
        return new OptionEntry<>("compat_backend", Component.translatable("aetherion_core.option.compat_backend"),
                new OptionControl.Cycle<>(() -> List.of(false, true)),
                () -> AetherionConfig.forceCompatBackend, AetherionConfig::setForceCompatBackend,
                compat -> compat ? Component.translatable("aetherion_core.option.backend.compat")
                        : Component.translatable("aetherion_core.option.backend.auto",
                                Component.translatable(modern ? "aetherion_core.option.backend.modern" : "aetherion_core.option.backend.compat")),
                value -> tooltip, EnumSet.of(OptionEntry.Flag.REBUILD_CHUNKS));
    }

    /**
     * Fills in lighter values for integrated GPUs and laptops, as pending edits: the player sees them
     * highlighted, Undo takes them back, Apply writes them. The shadow limits only matter with a pack.
     */
    private static OptionEntry<Boolean> laptopPreset() {
        String renderer = String.valueOf(com.mojang.blaze3d.platform.GlUtil.getRenderer());
        Component detected = Component.translatable(looksIntegrated(renderer)
                ? "aetherion_core.option.laptop_preset.integrated" : "aetherion_core.option.laptop_preset.dedicated", renderer);
        Tooltip tooltip = Tooltip.create(Component.translatable("aetherion_core.option.laptop_preset.tooltip")
                .append("\n\n").append(detected));
        OptionControl.Preset preset = new OptionControl.Preset(Component.translatable("aetherion_core.option.laptop_preset.action"), () -> {
            Map<String, Object> values = new LinkedHashMap<>();
            values.put("render_distance", 8);
            values.put("simulation_distance", 6);
            values.put("entity_distance", 0.75);
            values.put(GRAPHICS_ID, GraphicsStatus.FAST);
            values.put("clouds", CloudStatus.FAST);
            values.put("particles", ParticleStatus.DECREASED);
            values.put("biome_blend", 2);
            values.put("particle_distance", 48);
            values.put("particle_budget", 2000);
            for (String culling : List.of("entity_culling", "sight_culling", "decoration_culling", "map_atlas", "sign_text_cache", "leaf_culling", "occlusion_culling", "fog_culling", "face_culling",
                    "particle_occlusion_culling", "tiny_particle_culling")) {
                values.put(culling, true);
            }
            values.put("build_threads", 0);
            values.put("shadow_resolution", 1024);
            values.put("shader_render_scale", 75);
            values.put("shadow_distance_cap", 4);
            values.put("portal_distance_cap", 8);
            values.put("portal_render_scale", 75);
            return values;
        });
        return new OptionEntry<>(LAPTOP_PRESET_ID, Component.translatable("aetherion_core.option.laptop_preset"), preset,
                () -> false, value -> {
                }, value -> CommonComponents.EMPTY, value -> tooltip, EnumSet.noneOf(OptionEntry.Flag.class));
    }

    /** Integrated graphics by GL_RENDERER: Intel (not Arc), AMD's APU names, Apple, mobile and software renderers. */
    static boolean looksIntegrated(String renderer) {
        String r = renderer.toLowerCase(Locale.ROOT);
        if (r.contains("intel")) {
            return !r.contains("arc");
        }
        return r.contains("radeon(tm) graphics") || r.contains("radeon graphics") || r.contains("radeon(tm) vega")
                || r.contains("radeon vega") || r.contains("apple") || r.contains("adreno") || r.contains("mali")
                || r.contains("llvmpipe") || r.contains("microsoft basic");
    }

    /**
     * Phase 6.2: the pages for Video Settings, rebuilt while the screen is open when the shaderpacks
     * folder changes (checked once a second); packs dropped on the window are copied into it.
     */
    public static AetherionOptionsScreen.PageSource source(Minecraft minecraft) {
        return new AetherionOptionsScreen.PageSource() {
            private List<String> listed = List.of();

            @Override
            public List<OptionPage> build() {
                listed = ShaderPackManager.available();
                return VideoOptionPages.build(minecraft);
            }

            @Override
            public boolean stale() {
                return !ShaderPackManager.available().equals(listed);
            }

            @Override
            public void drop(List<java.nio.file.Path> paths) {
                for (String line : ShaderPackManager.addPacks(paths)) {
                    toast(minecraft, Component.literal(line));
                }
            }
        };
    }

    private static void toast(Minecraft minecraft, Component message) {
        SystemToast.addOrUpdate(minecraft.getToasts(), SystemToast.SystemToastId.PERIODIC_NOTIFICATION,
                Component.translatable("aetherion_core.options.page.shader_packs"), message);
    }

    /** Phase 6.2: loads the current pack again from disk (after editing its files). */
    private static OptionEntry<Boolean> reloadPack(Minecraft minecraft) {
        OptionControl.Action reload = new OptionControl.Action(Component.translatable("aetherion_core.option.reload_pack.action"), () -> {
            String pack = ShaderPackManager.currentName();
            if (pack == null) {
                toast(minecraft, Component.translatable("aetherion_core.option.pack_settings.none"));
                return;
            }
            ShaderPackManager.select(pack, message -> toast(minecraft, Component.literal(message)));
        });
        return new OptionEntry<>("reload_pack", Component.translatable("aetherion_core.option.reload_pack"), reload,
                () -> false, value -> {
                }, value -> CommonComponents.EMPTY, value -> OptionEntry.langTooltip("reload_pack"),
                EnumSet.noneOf(OptionEntry.Flag.class));
    }

    /** Phase 6.1: the current pack's own settings ({@link PackOptionPages}). */
    private static OptionEntry<Boolean> packSettings(Minecraft minecraft) {
        OptionControl.Action open = new OptionControl.Action(Component.translatable("aetherion_core.option.pack_settings.action"), () -> {
            if (minecraft.screen instanceof AetherionOptionsScreen video && video.isPending(SHADER_PACK_ID)) {
                // 8.1: these would be the settings of the pack that is still on, not the one chosen.
                toast(minecraft, Component.translatable("aetherion_core.option.pack_settings.pending"));
                return;
            }
            net.minecraft.client.gui.screens.Screen screen = PackOptionPages.screen(minecraft.screen);
            if (screen != null) {
                minecraft.setScreen(screen);
            } else {
                toast(minecraft, Component.translatable(ShaderPackManager.currentName() == null
                        ? "aetherion_core.option.pack_settings.none" : "aetherion_core.option.pack_settings.empty"));
            }
        });
        return new OptionEntry<>("pack_settings", Component.translatable("aetherion_core.option.pack_settings"), open,
                () -> false, value -> {
                }, value -> CommonComponents.EMPTY, value -> OptionEntry.langTooltip("pack_settings"),
                EnumSet.noneOf(OptionEntry.Flag.class));
    }

    private static OptionEntry<Boolean> openPackFolder() {
        OptionControl.Action open = new OptionControl.Action(Component.translatable("aetherion_core.option.open_pack_folder.action"),
                () -> Util.getPlatform().openPath(ShaderPackManager.directory()));
        return new OptionEntry<>("open_pack_folder", Component.translatable("aetherion_core.option.open_pack_folder"), open,
                () -> false, value -> {
                }, value -> CommonComponents.EMPTY, value -> OptionEntry.langTooltip("open_pack_folder"),
                EnumSet.noneOf(OptionEntry.Flag.class));
    }

    private static OptionPage page(String id, net.minecraft.world.level.ItemLike icon, OptionGroup... groups) {
        return new OptionPage(Component.translatable("aetherion_core.options.page." + id), List.of(groups), -1,
                new net.minecraft.world.item.ItemStack(icon));
    }

    private static OptionGroup group(String id, List<OptionEntry<?>> entries) {
        return new OptionGroup(Component.translatable("aetherion_core.options.group." + id), entries);
    }

    /** A checkbox over one of Aetherion's own settings (not a vanilla OptionInstance). */
    private static OptionEntry<Boolean> aetherionToggle(String id, BooleanSupplier getter, Consumer<Boolean> setter,
                                                        OptionEntry.Flag... flags) {
        Tooltip tooltip = OptionEntry.langTooltip(id);
        return new OptionEntry<>(id, Component.translatable("aetherion_core.option." + id), new OptionControl.Toggle(),
                getter::getAsBoolean, setter,
                value -> value ? CommonComponents.OPTION_ON : CommonComponents.OPTION_OFF,
                value -> tooltip, flags.length == 0 ? EnumSet.noneOf(OptionEntry.Flag.class) : EnumSet.copyOf(Arrays.asList(flags)));
    }

    private static OptionEntry<Integer> buildThreads() {
        Tooltip tooltip = OptionEntry.langTooltip("build_threads");
        return new OptionEntry<>("build_threads", Component.translatable("aetherion_core.option.build_threads"),
                slider(0, 16, p -> p, v -> v),
                () -> AetherionConfig.buildThreads,
                AetherionConfig::setBuildThreads,
                value -> value == 0
                        ? Component.translatable("aetherion_core.option.build_threads.auto")
                                .append(" (" + MeshWorkerPool.defaultThreads() + ")")
                        : Component.literal(Integer.toString(value)),
                value -> tooltip, EnumSet.of(OptionEntry.Flag.REBUILD_CHUNKS));
    }

    private static OptionEntry<Boolean> toggle(String id, OptionInstance<Boolean> option) {
        return OptionEntry.vanilla(id, option, new OptionControl.Toggle());
    }

    private static <T> OptionEntry<T> cycle(String id, OptionInstance<T> option, T[] values) {
        List<T> list = List.of(values);
        return OptionEntry.vanilla(id, option, new OptionControl.Cycle<>(() -> list));
    }

    private static <T> OptionControl.Slider<T> slider(int min, int max, IntFunction<T> from, ToIntFunction<T> to) {
        return new OptionControl.Slider<>(min, () -> max, from, to);
    }

    private static OptionControl.Slider<Integer> intRangeSlider(OptionInstance<Integer> option) {
        if (!(option.values() instanceof OptionInstance.IntRange range)) {
            throw new IllegalStateException("Expected an IntRange for " + option);
        }
        return slider(range.minInclusive(), range.maxInclusive(), p -> p, v -> v);
    }

    /** GUI scale's maximum depends on the current window size, so it is read every time. */
    private static OptionControl.Slider<Integer> guiScaleSlider(OptionInstance<Integer> option) {
        if (!(option.values() instanceof OptionInstance.ClampingLazyMaxIntRange range)) {
            throw new IllegalStateException("Expected a ClampingLazyMaxIntRange for " + option);
        }
        return new OptionControl.Slider<>(range.minInclusive(), range::maxInclusive, p -> p, v -> v);
    }

    /** 0..100 % in 1 % steps over a 0..1 double. */
    private static OptionControl.Slider<Double> unitSlider() {
        return slider(0, 100, p -> p / 100.0, v -> (int) Math.round(v * 100.0));
    }

    /** Same as vanilla's {@code UnitDouble.xmap(Mth::square, Math::sqrt)}: the slider moves in sqrt space. */
    private static OptionControl.Slider<Double> squaredUnitSlider() {
        return slider(0, 100, p -> (p / 100.0) * (p / 100.0), v -> (int) Math.round(Math.sqrt(v) * 100.0));
    }

    /** Vanilla builds this option inside VideoSettingsScreen, so it is rebuilt here the same way. */
    private static OptionEntry<Integer> fullscreenResolution(Window window) {
        Monitor monitor = window.findBestMonitor();
        if (monitor == null) {
            return null;
        }
        int maxIndex = monitor.getModeCount() - 1;
        return new OptionEntry<>(
                "fullscreen_resolution",
                Component.translatable("options.fullscreen.resolution"),
                new OptionControl.Slider<>(-1, () -> maxIndex, p -> p, v -> v),
                () -> window.getPreferredFullscreenVideoMode().map(monitor::getVideoModeIndex).orElse(-1),
                index -> window.setPreferredFullscreenVideoMode(index == -1 ? Optional.empty() : Optional.of(monitor.getMode(index))),
                index -> {
                    if (index == -1) {
                        return Component.translatable("options.fullscreen.current");
                    }
                    VideoMode mode = monitor.getMode(index);
                    return Component.translatable("aetherion_core.options.resolution_entry",
                            mode.getWidth(), mode.getHeight(), mode.getRefreshRate());
                },
                value -> OptionEntry.langTooltip("fullscreen_resolution"),
                EnumSet.of(OptionEntry.Flag.APPLY_VIDEO_MODE));
    }
}
