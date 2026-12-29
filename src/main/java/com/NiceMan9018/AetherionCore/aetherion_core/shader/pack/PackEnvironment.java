package com.NiceMan9018.AetherionCore.aetherion_core.shader.pack;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * The macros every pack sees: game and GL versions, OS, GPU vendor/renderer, quality settings,
 * and Aetherion's own. Packs test these with {@code #if}/{@code #ifdef}, both in GLSL and in
 * {@code shaders.properties}.
 * <p>
 * {@code AETHERION_DIMENSION_FLAG} tells a pack that the G-buffer can hold two worlds and that it
 * may read the per-pixel dimension flag.
 */
public record PackEnvironment(Map<String, String> defines, Set<String> features) {
    /** Bumped when the pack-facing contract (macros, flag encoding, extra uniforms) changes. */
    public static final int AETHERION_PACK_API = 2;

    /**
     * The Iris feature flags ({@code iris.features.*}, {@code IRIS_FEATURE_<NAME>}) Iris 1.8.14 knows.
     * Aetherion supports a subset ({@link #features}); the others are known but never offered.
     */
    public static final List<String> IRIS_FEATURES = List.of("SEPARATE_HARDWARE_SAMPLERS", "HIGHER_SHADOWCOLOR",
            "CUSTOM_IMAGES", "PER_BUFFER_BLENDING", "COMPUTE_SHADERS", "TESSELLATION_SHADERS", "ENTITY_TRANSLUCENT",
            "REVERSED_CULLING", "BLOCK_EMISSION_ATTRIBUTE", "CAN_DISABLE_WEATHER", "SSBO");

    /**
     * Supported on every context: {@code ENTITY_TRANSLUCENT} (translucent entities and block entities
     * route to {@code gbuffers_entities_translucent} / {@code gbuffers_block_translucent}),
     * {@code BLOCK_EMISSION_ATTRIBUTE} (terrain {@code at_midBlock.w} = the block's light emission,
     * 0 on other geometry) and {@code HIGHER_SHADOWCOLOR} (shadowcolor0-7).
     */
    public static final List<String> ALWAYS_SUPPORTED = List.of("ENTITY_TRANSLUCENT", "BLOCK_EMISSION_ATTRIBUTE",
            "HIGHER_SHADOWCOLOR");

    /** DH's material ids in order ({@code EDhApiBlockMaterial}). */
    private static final List<String> DH_BLOCKS = List.of("UNKNOWN", "LEAVES", "STONE", "WOOD", "METAL", "DIRT", "LAVA",
            "DEEPSLATE", "SNOW", "SAND", "TERRACOTTA", "NETHER_STONE", "WATER", "GRASS", "AIR", "ILLUMINATED");
    /** Defined while Distant Horizons draws its terrain through the pack. */
    public static final String DISTANT_HORIZONS = "DISTANT_HORIZONS";

    public PackEnvironment {
        defines = Collections.unmodifiableMap(new LinkedHashMap<>(defines));
        features = Collections.unmodifiableSet(new LinkedHashSet<>(features));
    }

    public PackEnvironment(Map<String, String> defines) {
        this(defines, Set.of());
    }

    /**
     * @param mcVersion   e.g. 12101 for 1.21.1
     * @param glVersion   e.g. 450
     * @param glslVersion e.g. 450
     * @param os          {@code System.getProperty("os.name")}
     * @param glVendor    {@code GL_VENDOR}
     * @param glRenderer  {@code GL_RENDERER}
     */
    public static PackEnvironment standard(int mcVersion, int glVersion, int glslVersion, String os, String glVendor,
                                           String glRenderer) {
        Map<String, String> d = new LinkedHashMap<>();
        d.put("MC_VERSION", Integer.toString(mcVersion));
        d.put("MC_GL_VERSION", Integer.toString(glVersion));
        d.put("MC_GLSL_VERSION", Integer.toString(glslVersion));

        String osName = os.toLowerCase(Locale.ROOT);
        d.put(osName.contains("win") ? "MC_OS_WINDOWS" : osName.contains("mac") ? "MC_OS_MAC"
                : osName.contains("linux") ? "MC_OS_LINUX" : "MC_OS_OTHER", "");

        String vendor = glVendor.toLowerCase(Locale.ROOT);
        d.put(vendor.contains("nvidia") ? "MC_GL_VENDOR_NVIDIA" : vendor.startsWith("ati ") || vendor.contains("amd")
                ? "MC_GL_VENDOR_ATI" : vendor.contains("intel") ? "MC_GL_VENDOR_INTEL"
                : vendor.contains("mesa") ? "MC_GL_VENDOR_MESA" : "MC_GL_VENDOR_OTHER", "");

        String renderer = glRenderer.toLowerCase(Locale.ROOT);
        d.put(renderer.contains("geforce") || renderer.contains("rtx") || renderer.contains("gtx")
                ? "MC_GL_RENDERER_GEFORCE" : renderer.contains("quadro") ? "MC_GL_RENDERER_QUADRO"
                : renderer.contains("radeon") ? "MC_GL_RENDERER_RADEON" : renderer.contains("intel")
                ? "MC_GL_RENDERER_INTEL" : renderer.contains("mesa") || renderer.contains("llvmpipe")
                ? "MC_GL_RENDERER_MESA" : "MC_GL_RENDERER_OTHER", "");

        d.put("MC_RENDER_QUALITY", "1.0");
        // renderStage values (4b.5); the numbers are Aetherion's, packs compare against the names.
        String[] stages = {"NONE", "SKY", "SUNSET", "CUSTOM_SKY", "SUN", "MOON", "STARS", "VOID", "TERRAIN_SOLID",
                "TERRAIN_CUTOUT_MIPPED", "TERRAIN_CUTOUT", "ENTITIES", "BLOCK_ENTITIES", "DESTROY", "OUTLINE", "DEBUG",
                "HAND_SOLID", "TERRAIN_TRANSLUCENT", "TRIPWIRE", "PARTICLES", "CLOUDS", "RAIN_SNOW", "WORLD_BORDER",
                "HAND_TRANSLUCENT"};
        for (int i = 0; i < stages.length; i++) {
            d.put("MC_RENDER_STAGE_" + stages[i], Integer.toString(i));
        }
        // Distant Horizons' block materials (dhMaterialId), always defined, as in Iris.
        for (int i = 0; i < DH_BLOCKS.size(); i++) {
            d.put("DH_BLOCK_" + DH_BLOCKS.get(i), Integer.toString(i));
        }
        d.put("MC_SHADOW_QUALITY", "1.0");
        d.put("MC_HAND_DEPTH", "0.125");
        // The normals/specular samplers are always bound (4b.5: flat defaults when the resource
        // pack has no such maps), so packs may use them; many only declare normal inputs then.
        d.put("MC_NORMAL_MAP", "");
        d.put("MC_SPECULAR_MAP", "");

        d.put("AETHERION", Integer.toString(AETHERION_PACK_API));
        d.put("AETHERION_DIMENSION_FLAG", "");
        d.put("AETHERION_WORLD_UNIFORMS", ""); // aetherion_world*[8], indexed by the flag (API 2)
        return new PackEnvironment(d, new LinkedHashSet<>(ALWAYS_SUPPORTED));
    }

    /**
     * The Iris version reported with {@link #withIris}: Iris 1.8.14. Packs key workarounds for Iris
     * bugs to {@code IRIS_VERSION}; on 1.21.1 Complementary's apply below 1.8.5 (moon discarded in
     * the sky) and below 1.8.14 (sun drawn as the moon), neither of which Aetherion has.
     */
    public static final int IRIS_VERSION = 10814;

    /**
     * These macros plus what Iris tells every pack (the {@code IS_IRIS} path): {@code IS_IRIS},
     * {@code IRIS_VERSION}, {@code IRIS_HAS_TRANSLUCENCY_SORTING} (sections and their quads are
     * sorted back to front, verified in 7.5) and {@code IRIS_TAG_SUPPORT} (block tags in
     * block.properties; 2 as in Iris 1.8.14). Left out because Aetherion does not have them:
     * {@code IRIS_HAS_CONNECTED_TEXTURES}.
     * The {@code IRIS_FEATURE_*} flags do not depend on this: see {@link #features} and {@link #forPack}.
     */
    public PackEnvironment withIris() {
        Map<String, String> d = new LinkedHashMap<>(defines);
        d.put("IS_IRIS", "");
        d.put("IRIS_VERSION", Integer.toString(IRIS_VERSION));
        d.put("IRIS_HAS_TRANSLUCENCY_SORTING", "");
        d.put("IRIS_TAG_SUPPORT", "2");
        return new PackEnvironment(d, features);
    }

    /**
     * With feature {@code CUSTOM_IMAGES}: the pack may declare {@code image.<name>} and run compute
     * programs. Only on a context with compute shaders (GL 4.3).
     */
    public PackEnvironment withCustomImages() {
        return withFeature("CUSTOM_IMAGES");
    }

    /**
     * With feature {@code SSBO}: the pack may declare {@code bufferObject.<index>} shader storage
     * buffers. Only on a context with them (GL 4.3).
     */
    public PackEnvironment withStorageBuffers() {
        return withFeature("SSBO");
    }

    /** With more macros that have no value: the resource pack's {@code MC_TEXTURE_FORMAT_*} (IP.6). */
    public PackEnvironment withMacros(java.util.List<String> names) {
        Map<String, String> d = new LinkedHashMap<>(defines);
        names.forEach(name -> d.put(name, ""));
        return new PackEnvironment(d, features);
    }

    /** With {@code DISTANT_HORIZONS}: the pack's {@code dh_*} programs are loaded. */
    public PackEnvironment withDistantHorizons() {
        return withMacros(List.of(DISTANT_HORIZONS));
    }

    public boolean distantHorizons() {
        return defines.containsKey(DISTANT_HORIZONS);
    }

    /** With Iris feature flag {@code name} (one of {@link #IRIS_FEATURES}) supported. */
    public PackEnvironment withFeature(String name) {
        Set<String> f = new LinkedHashSet<>(features);
        f.add(name);
        return new PackEnvironment(defines, f);
    }

    /** Whether {@code name}, as a pack writes it in {@code iris.features.*}, is a supported flag. */
    public boolean supports(String name) {
        return features.contains(canonicalFeature(name));
    }

    /** Iris's reading of a flag name: case ignored, the old spelling {@code TESSELATION_SHADERS} accepted. */
    public static String canonicalFeature(String name) {
        String upper = name.toUpperCase(Locale.ROOT);
        return upper.equals("TESSELATION_SHADERS") ? "TESSELLATION_SHADERS" : upper;
    }

    /**
     * The macros {@code shaders.properties} is read with: these plus {@code IRIS_FEATURE_<NAME>} for
     * every supported flag, as Iris does, so a pack can test them before it lists them.
     */
    public Map<String, String> propertiesDefines() {
        Map<String, String> d = new LinkedHashMap<>(defines);
        for (String feature : features) {
            d.putIfAbsent("IRIS_FEATURE_" + feature, "");
        }
        return d;
    }

    /**
     * The environment the pack's programs and id files are compiled with: these macros plus
     * {@code IRIS_FEATURE_<name>} for each flag of {@code iris.features.optional} that is supported,
     * spelled as the pack wrote it (Iris 1.8.14 does the same; required flags are not defined).
     */
    public PackEnvironment forPack(List<String> optional) {
        Map<String, String> d = new LinkedHashMap<>(defines);
        for (String name : optional) {
            if (supports(name)) {
                d.putIfAbsent("IRIS_FEATURE_" + name, "");
            }
        }
        return new PackEnvironment(d, features);
    }

    /** The flags of {@code required} that are not supported (unknown names included), in order. */
    public List<String> missing(List<String> required) {
        List<String> out = new ArrayList<>();
        for (String name : required) {
            if (!supports(name)) {
                out.add(name);
            }
        }
        return out;
    }

    /**
     * These macros plus {@code MC_<extension>} for each GL extension the driver reports, as OptiFine
     * and Iris define them: packs gate features on them, e.g. Bliss only voxelizes its flood-fill
     * lighting under {@code MC_GL_EXT_shader_image_load_store}. Names that are not GL extension names
     * ({@code GL_} followed by letters, digits and underscores) are skipped.
     */
    public PackEnvironment withExtensions(java.util.Collection<String> extensions) {
        Map<String, String> d = new LinkedHashMap<>(defines);
        for (String extension : extensions) {
            if (extension != null && extension.matches("GL_[A-Za-z0-9_]+")) {
                d.putIfAbsent("MC_" + extension, "");
            }
        }
        return new PackEnvironment(d, features);
    }

    public static PackEnvironment of(Map<String, String> defines) {
        return new PackEnvironment(defines);
    }
}
