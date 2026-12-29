package com.NiceMan9018.AetherionCore.aetherion_core.shader.pack;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import javax.annotation.Nullable;

/**
 * The programs used for one dimension folder ({@code world0}, {@code world-1}, ... or the root):
 * the folder's own files where it has them, the root's otherwise. Programs switched off in
 * {@code shaders.properties} are absent.
 */
public final class ProgramSet {
    private final String folder;
    private final Map<String, ProgramSource> programs;
    private final Map<String, List<ComputeSource>> computes;

    ProgramSet(String folder, Map<String, ProgramSource> programs) {
        this(folder, programs, Map.of());
    }

    ProgramSet(String folder, Map<String, ProgramSource> programs, Map<String, List<ComputeSource>> computes) {
        this.folder = folder;
        this.programs = Collections.unmodifiableMap(programs);
        this.computes = Collections.unmodifiableMap(computes);
    }

    /** Compute programs by the pass they run in ({@code setup}, {@code shadow}, {@code composite2}, ...), in pipeline order. */
    public Map<String, List<ComputeSource>> computes() {
        return computes;
    }

    /** The compute programs of one pass, in dispatch order; empty if it has none. */
    public List<ComputeSource> computes(String pass) {
        return computes.getOrDefault(pass, List.of());
    }

    /** "" for the root. */
    public String folder() {
        return folder;
    }

    /** Present and enabled programs by name, in pipeline order. */
    public Map<String, ProgramSource> programs() {
        return programs;
    }

    @Nullable
    public ProgramSource get(String name) {
        return programs.get(name);
    }

    /**
     * The program that draws {@code name}'s geometry: itself, or the first present program down its
     * fallback chain. Null if none is (the geometry is then drawn without a pack program).
     */
    @Nullable
    public ProgramSource resolve(String name) {
        for (String current = name; current != null; current = ProgramNames.fallback(current)) {
            ProgramSource program = programs.get(current);
            if (program != null) {
                return program;
            }
        }
        return null;
    }

    /** Present programs of one stage, in execution order (e.g. composite, composite1, ...). */
    public List<ProgramSource> stage(ProgramNames.Stage stage) {
        List<ProgramSource> out = new ArrayList<>();
        for (ProgramSource program : programs.values()) {
            if (program.stage() == stage) {
                out.add(program);
            }
        }
        return out;
    }
}
