package com.NiceMan9018.AetherionCore.aetherion_core.api.viewport;

/** An open viewport. Closing the last handle of a feed tears its secondary level down. */
public interface ViewportHandle extends AutoCloseable {

    ViewportDescriptor descriptor();

    /** Moves the portal, e.g. when the gateway's exit changes. Render thread only. */
    void update(PortalShape shape, PortalTransform transform);

    boolean isOpen();

    /**
     * False while the world behind the portal cannot be drawn as it should be yet, which can take seconds the
     * first time with a shader pack. A portal may be shown before; the world behind it then has the light of the player's.
     */
    default boolean isReady() {
        return true;
    }

    /**
     * Where the two worlds meet, in the viewer's world, for the light they give each other there. For portals whose
     * {@link PortalShape} is not always their opening, as when the camera is about to pass it. Render thread only.
     *
     * @param shown whether the world behind is to be seen in it already; light fades in from then on
     */
    default void opening(PortalShape.Rect opening, boolean shown) {
    }

    /**
     * How much of the opening the world behind shows in: at 0 nothing, then an ellipse that grows from the middle, at 1 all of
     * it. What is before the portal's surface shows around it, so a surface of its own has to lie behind {@link PortalShape}.
     * At 0 the world is made ready all the same ({@link #isBuilt}). Only for a {@link PortalShape.Rect}. Render thread only.
     */
    default void reveal(float open) {
    }

    /** Whether all that would be seen through the opening from here has been built, as far as its chunks have arrived. */
    default boolean isBuilt() {
        return true;
    }

    /**
     * The colour this portal shines in, for its edge while it opens, and for shader packs in Aetherion's own format.
     *
     * @param rgb 0xRRGGBB, 0 for none
     */
    default void glow(int rgb) {
    }

    /** The world behind the portal, for entities of the client's own; null once closed. Render thread only. */
    @javax.annotation.Nullable
    default net.minecraft.client.multiplayer.ClientLevel level() {
        return null;
    }

    /**
     * True when this viewport shows the world the player has just left through a portal, with the chunks it had then:
     * the feed only needs to deliver what changed since, and what was missing.
     */
    default boolean resumed() {
        return false;
    }

    /**
     * The player has just walked through this portal to another place in the same dimension: the world behind it becomes their own,
     * as a respawn does between dimensions ({@link SecondaryLevelFeed#promotable}), and the one they leave can go on
     * as the view back ({@link #resumed}). The player stays the same object. The viewport is closed by this. From here
     * on the server's packets are about the new world, so it must know. Render thread only.
     *
     * @return false if nothing was changed: too far from the portal, or nothing there yet to stand on
     */
    default boolean enter() {
        return false;
    }

    /** Idempotent. Render thread only. */
    @Override
    void close();
}
