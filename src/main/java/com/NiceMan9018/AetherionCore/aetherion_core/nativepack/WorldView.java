package com.NiceMan9018.AetherionCore.aetherion_core.nativepack;

import com.NiceMan9018.AetherionCore.aetherion_core.shader.uniform.UniformValues;
import java.util.ArrayList;
import java.util.List;
import javax.annotation.Nullable;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector4f;

/**
 * What a pack keeps of one world on the screen, the player's or one behind a portal: what its shaders know about it and
 * its shadow maps. All of it stays with the world when the player walks through a portal, so nothing starts over then.
 */
final class WorldView implements AutoCloseable {
    /** Part of a target, in its pixels. */
    record Part(int x, int y, int width, int height) {
        /** All that is seen between these edges, which go from 0 to 1, and a little around that. */
        static Part of(float left, float bottom, float right, float top, int width, int height) {
            int x = Mth.clamp(Mth.floor(left * width) - 2, 0, width);
            int y = Mth.clamp(Mth.floor(bottom * height) - 2, 0, height);
            return new Part(x, y, Mth.clamp(Mth.ceil(right * width) + 2, 0, width) - x, Mth.clamp(Mth.ceil(top * height) + 2, 0, height) - y);
        }
    }

    /** Portals in one world whose surfaces its shaders know. */
    static final int MAX_PORTALS = 7;
    /** From one frame to the next the camera does not get farther than this, unless it jumps. */
    private static final double JUMP = 16.0;

    final UniformValues values = new UniformValues();
    final FrameBlock frame = new FrameBlock();
    /** Made when a world with a sky is first drawn. */
    @Nullable
    ShadowCascades shadows;
    /** What marks its pixels in the stencil; 0: the player's world. */
    private int mark;
    /** Where on the screen it shows, 0 to 1. */
    private float left;
    private float bottom;
    private float right = 1.0F;
    private float top = 1.0F;
    /** The plane behind which it is seen, relative to the camera. */
    private final Vector4f entry = new Vector4f(0.0F, 0.0F, 0.0F, 1.0F);
    /** The surfaces in it that others are seen through. */
    private final List<Vector4f> portals = new ArrayList<>();
    /** Where it and others meet and give each other light. */
    List<Opening> openings = List.of();
    private Vec3 eye = Vec3.ZERO;
    private int lastFrame = Integer.MIN_VALUE;
    private boolean continued;

    /** It is the player's world in this frame. */
    void showEverywhere() {
        show(0, new Vector4f(0.0F, 0.0F, 0.0F, 1.0F), 0.0F, 0.0F, 1.0F, 1.0F);
    }

    /** It shows through a portal in this frame. */
    void show(int mark, Vector4f entry, float left, float bottom, float right, float top) {
        this.mark = mark;
        this.entry.set(entry);
        portals.clear();
        this.left = left;
        this.bottom = bottom;
        this.right = right;
        this.top = top;
    }

    int mark() {
        return mark;
    }

    /** Another world shows through a portal in this one. */
    void addPortal(Vector4f plane) {
        if (portals.size() < MAX_PORTALS) {
            portals.add(plane);
        }
    }

    /** Tells its shaders where it begins and where others do. */
    void placePortals() {
        frame.portals(entry, portals);
        frame.openings(openings);
    }

    boolean behindPortal() {
        return mark != 0;
    }

    /** It is drawn in this frame, seen from there. */
    void start(int frame, Vec3 eye) {
        continued = lastFrame == frame - 1 && eye.distanceToSqr(this.eye) < JUMP * JUMP;
        if (!continued) {
            values.restartSmoothing();
        }
        lastFrame = frame;
        this.eye = eye;
    }

    /** Whether the frame before showed it too, from nearly the same place: only then are its pictures of any help. */
    boolean continued() {
        return continued;
    }

    int lastFrame() {
        return lastFrame;
    }

    /** Where it shows in a target of this size. */
    Part part(int width, int height) {
        return Part.of(left, bottom, right, top, width, height);
    }

    @Override
    public void close() {
        frame.close();
        if (shadows != null) {
            shadows.close();
            shadows = null;
        }
    }
}
