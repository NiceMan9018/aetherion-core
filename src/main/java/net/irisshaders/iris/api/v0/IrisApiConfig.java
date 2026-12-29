package net.irisshaders.iris.api.v0;

/** Aetherion Core's implementation of the public Iris API config (see {@link IrisApi}). */
public interface IrisApiConfig {
    /** Whether shader packs are turned on. */
    boolean areShadersEnabled();

    /** Turns shader packs off, or back on with the last pack used, and applies it. */
    void setShadersEnabledAndApply(boolean enabled);
}
