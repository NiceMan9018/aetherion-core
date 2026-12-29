package com.NiceMan9018.AetherionCore.aetherion_core.shader.pipeline;

/**
 * Hands a program that is linked already ({@link ProgramWarmup}) to the {@code ShaderInstance} being
 * constructed: {@code ProgramManagerMixin} gives it out instead of a new one and skips the linking.
 */
public final class PrelinkedProgram {
    /** The GL program for the next ShaderInstance, or 0. */
    public static int pending;

    private PrelinkedProgram() {
    }
}
