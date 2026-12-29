package com.NiceMan9018.AetherionCore.aetherion_core.nativepack;

import com.NiceMan9018.AetherionCore.aetherion_core.shader.pipeline.FramebufferBinding;
import com.NiceMan9018.AetherionCore.aetherion_core.shader.target.PixelUnpack;
import com.mojang.blaze3d.platform.GlStateManager;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import javax.annotation.Nullable;
import org.lwjgl.opengl.GL11C;
import org.lwjgl.opengl.GL12C;
import org.lwjgl.opengl.GL13C;
import org.lwjgl.opengl.GL20C;
import org.lwjgl.opengl.GL30C;
import org.lwjgl.opengl.GL33C;

/**
 * The textures a pack draws into. Every one, like the depth buffer and the shadow cascades, has a texture unit of
 * its own for as long as the pack runs, above those the game knows: bound once a frame, not once a pass, and
 * nothing of the game's texture state has to be put back. Nothing here is newer than OpenGL 3.3, where a texture has
 * to be bound to be changed: that happens on its own unit.
 */
final class PackTextures implements AutoCloseable {
    /** The game keeps track of units 0 to 11. */
    private static final int FIRST_UNIT = 16;
    static final int DEPTH_UNIT = FIRST_UNIT;
    static final int SOLID_DEPTH_UNIT = FIRST_UNIT + 1;
    static final int SHADOW_COMPARE_UNIT = FIRST_UNIT + 2;
    static final int SHADOW_DEPTH_UNIT = FIRST_UNIT + 3;
    private static final int FIRST_TARGET_UNIT = FIRST_UNIT + 4;

    private static final class Target {
        final PackManifest.Target declared;
        final TargetFormat format;
        /** {@code GL_TEXTURE_2D} or {@code GL_TEXTURE_3D}. */
        final int type;
        final int unit;
        /** Something that runs needs it. */
        boolean used;
        /** Drawn into this frame; and last frame's picture, for targets that keep it. */
        int texture;
        int previous;
        int width;
        int height;

        Target(PackManifest.Target declared, int unit) {
            this.declared = declared;
            this.format = TargetFormat.of(declared);
            this.type = declared.depth() > 0 ? GL12C.GL_TEXTURE_3D : GL11C.GL_TEXTURE_2D;
            this.unit = unit;
        }
    }

    /** A framebuffer over some targets, made when first asked for. */
    private record Key(List<Integer> textures, int depth, int layer) {
    }

    private final Map<String, Target> targets = new LinkedHashMap<>();
    private final Map<Key, Integer> framebuffers = new HashMap<>();
    final int unitsNeeded;
    private int width;
    private int height;
    private int depthFormat;
    /** The depth of the world drawn now, without water and all that. */
    private final DepthBuffer solid = new DepthBuffer(SOLID_DEPTH_UNIT);
    /**
     * The worlds behind portals, each in its own pixels; 0, right at the eye, everywhere else. The marks of the main
     * stencil are in here too: a pass can only test against a depth buffer that it does not read.
     */
    private final DepthBuffer far = new DepthBuffer(DEPTH_UNIT);
    private boolean fresh;

    PackTextures(PackManifest manifest) {
        int unit = FIRST_TARGET_UNIT;
        for (PackManifest.Target target : manifest.targets().values()) {
            targets.put(target.name(), new Target(target, unit));
            unit += target.keep() ? 2 : 1;
        }
        unitsNeeded = unit;
    }

    /** Whether the graphics card has a texture unit for every target; one with OpenGL 3.3 has 48 at least. */
    void checkUnits() {
        int most = GL11C.glGetInteger(GL20C.GL_MAX_COMBINED_TEXTURE_IMAGE_UNITS);
        if (unitsNeeded > most) {
            throw new IllegalArgumentException("the pack has too many targets for this graphics card: " + unitsNeeded + " texture units, it has " + most);
        }
    }

    /** Something that runs reads or writes these; only such targets get memory. */
    void use(List<String> names) {
        for (String name : names) {
            Target target = targets.get(name);
            if (target == null && name.endsWith(PackManifest.PREVIOUS)) {
                target = targets.get(name.substring(0, name.length() - PackManifest.PREVIOUS.length()));
            }
            if (target != null) {
                target.used = true;
            }
        }
    }

    /** A picture as a shader sees it. */
    private record Sampler(String type, String name, int unit) {
    }

    private List<Sampler> samplers(List<String> inputs) {
        List<Sampler> out = new ArrayList<>();
        for (String input : inputs) {
            switch (input) {
                case PackManifest.DEPTH -> out.add(new Sampler("sampler2D", "depth", DEPTH_UNIT));
                case PackManifest.SOLID_DEPTH -> out.add(new Sampler("sampler2D", "solidDepth", SOLID_DEPTH_UNIT));
                case PackManifest.SHADOWS -> {
                    out.add(new Sampler("sampler2DArrayShadow", "shadowMap", SHADOW_COMPARE_UNIT));
                    out.add(new Sampler("sampler2DArray", "shadowDepth", SHADOW_DEPTH_UNIT));
                }
                default -> {
                    boolean previous = !targets.containsKey(input);
                    Target target = targets.get(previous ? input.substring(0, input.length() - PackManifest.PREVIOUS.length()) : input);
                    out.add(new Sampler((target.format.integer ? "usampler" : "sampler") + (target.declared.depth() > 0 ? "3D" : "2D"), input,
                            target.unit + (previous ? 1 : 0)));
                }
            }
        }
        return out;
    }

    /** The GLSL declarations of a program's inputs. */
    String declare(List<String> inputs) {
        StringBuilder out = new StringBuilder();
        samplers(inputs).forEach(sampler -> out.append("uniform ").append(sampler.type).append(' ').append(sampler.name).append(";\n"));
        return out.toString();
    }

    /** The texture unit of each of them, for {@link GlProgram#link}. */
    Map<String, Integer> units(List<String> inputs) {
        Map<String, Integer> out = new HashMap<>();
        samplers(inputs).forEach(sampler -> out.put(sampler.name, sampler.unit));
        return out;
    }

    boolean holdsNumbers(String name) {
        Target target = targets.get(name);
        return target != null && target.format.integer;
    }

    /** The GLSL declarations of a fragment shader's outputs: a colour for each, a number for integer formats. */
    String declareOutputs(List<String> outputs) {
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < outputs.size(); i++) {
            Target target = targets.get(outputs.get(i));
            out.append("layout(location = ").append(i).append(") out ")
                    .append(target == null ? "vec4" : target.format.outputType()).append(' ').append(outputs.get(i)).append(";\n");
        }
        return out.toString();
    }

    /**
     * Makes the textures for a screen of this size; those kept between frames start out black. Tables stay.
     *
     * @param depthFormat of the game's depth buffer
     */
    void resize(int width, int height, int depthFormat) {
        if (depthFormat != this.depthFormat) {
            this.depthFormat = depthFormat;
            solid.release();
            far.release();
        }
        if (width == this.width && height == this.height) {
            return;
        }
        release(false);
        this.width = width;
        this.height = height;
        for (Target target : targets.values()) {
            boolean table = target.declared.table();
            if (target.texture != 0 || !target.used) {
                continue;
            }
            target.width = table ? target.declared.width() : Math.max(1, Math.round(width * target.declared.scale()));
            target.height = table ? target.declared.height() : Math.max(1, Math.round(height * target.declared.scale()));
            target.texture = texture(target, target.unit);
            if (target.declared.keep()) {
                target.previous = texture(target, target.unit + 1);
            }
        }
        restoreUnit();
        fresh = true;
    }

    /** Binds a texture to one of the pack's units; {@link #restoreUnit} when done. */
    static void bind(int unit, int type, int texture) {
        GL13C.glActiveTexture(GL13C.GL_TEXTURE0 + unit);
        GL11C.glBindTexture(type, texture);
    }

    /** The unit the game believes to be the active one. */
    static void restoreUnit() {
        GL13C.glActiveTexture(GlStateManager._getActiveTexture());
    }

    private static int texture(Target target, int unit) {
        int type = target.type;
        int texture = GL11C.glGenTextures();
        bind(unit, type, texture);
        boolean mips = target.declared.mips() && !target.format.integer;
        int layers = Math.max(1, target.declared.depth());
        int levels = mips ? 32 - Integer.numberOfLeadingZeros(Math.max(target.width, Math.max(target.height, layers))) : 1;
        int data = target.format.integer ? GL30C.GL_RED_INTEGER : GL11C.GL_RGBA; // there is none, but it has to be a kind that fits
        int number = target.format.integer ? GL11C.GL_UNSIGNED_INT : GL11C.GL_FLOAT;
        try (PixelUnpack ignored = PixelUnpack.tight()) {
            for (int level = 0; level < levels; level++) {
                int w = Math.max(1, target.width >> level);
                int h = Math.max(1, target.height >> level);
                if (type == GL12C.GL_TEXTURE_3D) {
                    GL12C.glTexImage3D(type, level, target.format.gl, w, h, Math.max(1, layers >> level), 0, data, number, (ByteBuffer) null);
                } else {
                    GL11C.glTexImage2D(type, level, target.format.gl, w, h, 0, data, number, (ByteBuffer) null);
                }
            }
        }
        GL11C.glTexParameteri(type, GL12C.GL_TEXTURE_MAX_LEVEL, levels - 1);
        parameters(type, target.declared.linear() && !target.format.integer ? GL11C.GL_LINEAR : GL11C.GL_NEAREST);
        if (mips) {
            GL11C.glTexParameteri(type, GL11C.GL_TEXTURE_MIN_FILTER,
                    target.declared.linear() ? GL11C.GL_LINEAR_MIPMAP_LINEAR : GL11C.GL_NEAREST_MIPMAP_NEAREST);
        }
        if (target.declared.repeat()) {
            GL11C.glTexParameteri(type, GL11C.GL_TEXTURE_WRAP_S, GL11C.GL_REPEAT);
            GL11C.glTexParameteri(type, GL11C.GL_TEXTURE_WRAP_T, GL11C.GL_REPEAT);
            GL11C.glTexParameteri(type, GL12C.GL_TEXTURE_WRAP_R, GL11C.GL_REPEAT);
        }
        blacken(target, texture, levels, layers);
        return texture;
    }

    /** What the settings leave undrawn is black, not what was in this memory before. */
    private static void blacken(Target target, int texture, int levels, int layers) {
        int framebuffer = GL30C.glGenFramebuffers();
        boolean scissor = GL11C.glIsEnabled(GL11C.GL_SCISSOR_TEST);
        GL11C.glDisable(GL11C.GL_SCISSOR_TEST);
        try (BoundFramebuffer ignored = BoundFramebuffer.of(framebuffer)) {
            for (int level = 0; level < levels; level++) {
                for (int layer = 0; layer < Math.max(1, layers >> level); layer++) {
                    attach(target, 0, texture, level, layer);
                    if (target.format.integer) {
                        GL30C.glClearBufferuiv(GL11C.GL_COLOR, 0, new int[4]);
                    } else {
                        GL30C.glClearBufferfv(GL11C.GL_COLOR, 0, new float[4]);
                    }
                }
            }
        }
        if (scissor) {
            GL11C.glEnable(GL11C.GL_SCISSOR_TEST);
        }
        GL30C.glDeleteFramebuffers(framebuffer);
    }

    /** To the bound framebuffer. */
    private static void attach(Target target, int output, int texture, int level, int layer) {
        if (target.type == GL12C.GL_TEXTURE_3D) {
            GL30C.glFramebufferTextureLayer(GL30C.GL_FRAMEBUFFER, GL30C.GL_COLOR_ATTACHMENT0 + output, texture, level, layer);
        } else {
            GL30C.glFramebufferTexture2D(GL30C.GL_FRAMEBUFFER, GL30C.GL_COLOR_ATTACHMENT0 + output, target.type, texture, level);
        }
    }

    /** Of the texture bound to the active unit. */
    static void parameters(int type, int filter) {
        GL11C.glTexParameteri(type, GL11C.GL_TEXTURE_MIN_FILTER, filter);
        GL11C.glTexParameteri(type, GL11C.GL_TEXTURE_MAG_FILTER, filter);
        GL11C.glTexParameteri(type, GL11C.GL_TEXTURE_WRAP_S, GL12C.GL_CLAMP_TO_EDGE);
        GL11C.glTexParameteri(type, GL11C.GL_TEXTURE_WRAP_T, GL12C.GL_CLAMP_TO_EDGE);
    }

    /** Whether the pictures of last frame are no good: the first frame, or the first after a change of size. */
    boolean takeFresh() {
        boolean was = fresh;
        fresh = false;
        return was;
    }

    /** What was drawn last frame becomes {@code <name>Previous}. */
    void swapKept() {
        for (Target target : targets.values()) {
            if (target.declared.keep()) {
                int texture = target.texture;
                target.texture = target.previous;
                target.previous = texture;
            }
        }
    }

    /**
     * Start of the frame: targets that want it get their first value.
     *
     * @param small only those of another size than the screen's, for another world in the same frame
     */
    void clear(boolean small) {
        for (Target target : targets.values()) {
            List<Float> value = target.declared.clear();
            if (value.isEmpty() || target.texture == 0 || small && target.declared.fullSize()) {
                continue;
            }
            GlStateManager._glBindFramebuffer(GL30C.GL_FRAMEBUFFER, framebuffer(List.of(target.declared.name()), 0, false, 0));
            if (target.format.integer) {
                int[] numbers = new int[4];
                for (int i = 0; i < 4; i++) {
                    numbers[i] = Math.round(value.get(i));
                }
                GL30C.glClearBufferuiv(GL11C.GL_COLOR, 0, numbers);
            } else {
                GL30C.glClearBufferfv(GL11C.GL_COLOR, 0, new float[] {value.get(0), value.get(1), value.get(2), value.get(3)});
            }
        }
    }

    /** Those of the screen's size that start with a value: for a world behind a portal a shader writes it, in its pixels. */
    List<String> started() {
        return targets.values().stream().filter(target -> target.used && target.declared.fullSize() && !target.declared.clear().isEmpty())
                .map(target -> target.declared.name()).toList();
    }

    /** What sets them, as GLSL. */
    String startValues() {
        StringBuilder out = new StringBuilder();
        for (String name : started()) {
            Target target = targets.get(name);
            out.append("    ").append(name).append(" = ").append(target.format.outputType()).append("(vec4(")
                    .append(String.join(", ", target.declared.clear().stream().map(value -> Float.toString(value)).toList())).append("));\n");
        }
        return out.toString();
    }

    /** Self-test: targets with values that are no numbers, which spread into everything that reads them. */
    Map<String, Integer> invalidValues() {
        Map<String, Integer> out = new java.util.TreeMap<>();
        for (Target target : targets.values()) {
            if (target.format.integer || target.texture == 0) {
                continue;
            }
            java.nio.FloatBuffer values = org.lwjgl.system.MemoryUtil.memAllocFloat(
                    target.width * target.height * Math.max(1, target.declared.depth()) * 4);
            try {
                bind(target.unit, target.type, target.texture);
                GL11C.glGetTexImage(target.type, 0, GL11C.GL_RGBA, GL11C.GL_FLOAT, values);
                restoreUnit();
                int invalid = 0;
                while (values.hasRemaining()) {
                    invalid += Float.isFinite(values.get()) ? 0 : 1;
                }
                if (invalid > 0) {
                    out.put(target.declared.name(), invalid);
                }
            } finally {
                org.lwjgl.system.MemoryUtil.memFree(values);
            }
        }
        return out;
    }

    void bindAll() {
        for (Target target : targets.values()) {
            bind(target.unit, target.type, target.texture);
            if (target.previous != 0) {
                bind(target.unit + 1, target.type, target.previous);
            }
        }
        bind(SOLID_DEPTH_UNIT, GL11C.GL_TEXTURE_2D, solid.texture);
        restoreUnit();
    }

    /** The pictures that each world on the screen has its own of. */
    void bindWorld(int depthTexture, @Nullable ShadowCascades shadows) {
        int shadowTexture = shadows == null ? 0 : shadows.texture();
        bind(DEPTH_UNIT, GL11C.GL_TEXTURE_2D, depthTexture);
        bind(SHADOW_COMPARE_UNIT, GL30C.GL_TEXTURE_2D_ARRAY, shadowTexture);
        GL33C.glBindSampler(SHADOW_COMPARE_UNIT, shadows == null ? 0 : shadows.compareSampler());
        bind(SHADOW_DEPTH_UNIT, GL30C.GL_TEXTURE_2D_ARRAY, shadowTexture);
        restoreUnit();
    }

    /** Nothing of the pack's stays bound: a texture that is still bound cannot be freed, and other code could sample it. */
    void unbindAll() {
        for (Target target : targets.values()) {
            bind(target.unit, target.type, 0);
            if (target.declared.keep()) {
                bind(target.unit + 1, target.type, 0);
            }
        }
        for (int unit = DEPTH_UNIT; unit < FIRST_TARGET_UNIT; unit++) {
            bind(unit, GL11C.GL_TEXTURE_2D, 0);
            GL11C.glBindTexture(GL30C.GL_TEXTURE_2D_ARRAY, 0);
            GL33C.glBindSampler(unit, 0);
        }
        restoreUnit();
    }

    /** A depth buffer like the game's, so that one can be copied into the other. */
    private final class DepthBuffer {
        private final int unit;
        int texture;
        int framebuffer;

        /** @param unit where its texture may be bound to be made */
        DepthBuffer(int unit) {
            this.unit = unit;
        }

        DepthBuffer made() {
            if (texture != 0) {
                return this;
            }
            texture = GL11C.glGenTextures();
            // The game asks for "a depth buffer" without saying how many bits. Only a texture made the same way is sure
            // to get the same ones, which the copy needs.
            boolean stencil = depthFormat == GL30C.GL_DEPTH32F_STENCIL8 || depthFormat == GL30C.GL_DEPTH24_STENCIL8;
            bind(unit, GL11C.GL_TEXTURE_2D, texture);
            try (PixelUnpack ignored = PixelUnpack.tight()) {
                GL11C.glTexImage2D(GL11C.GL_TEXTURE_2D, 0, depthFormat, width, height, 0,
                        stencil ? GL30C.GL_DEPTH_STENCIL : GL11C.GL_DEPTH_COMPONENT,
                        depthFormat == GL30C.GL_DEPTH32F_STENCIL8 ? GL30C.GL_FLOAT_32_UNSIGNED_INT_24_8_REV
                                : stencil ? GL30C.GL_UNSIGNED_INT_24_8 : GL11C.GL_FLOAT, (ByteBuffer) null);
            }
            GL11C.glTexParameteri(GL11C.GL_TEXTURE_2D, GL12C.GL_TEXTURE_MAX_LEVEL, 0);
            parameters(GL11C.GL_TEXTURE_2D, GL11C.GL_NEAREST);
            restoreUnit();
            framebuffer = GL30C.glGenFramebuffers();
            try (BoundFramebuffer ignored = BoundFramebuffer.of(framebuffer)) {
                GL30C.glFramebufferTexture2D(GL30C.GL_FRAMEBUFFER, stencil ? GL30C.GL_DEPTH_STENCIL_ATTACHMENT : GL30C.GL_DEPTH_ATTACHMENT,
                        GL11C.GL_TEXTURE_2D, texture, 0);
                GL11C.glDrawBuffer(GL11C.GL_NONE);
                GL11C.glReadBuffer(GL11C.GL_NONE);
            }
            return this;
        }

        void copy(int from, WorldView.Part part, int what) {
            GlStateManager._glBindFramebuffer(GL30C.GL_READ_FRAMEBUFFER, from);
            GlStateManager._glBindFramebuffer(GL30C.GL_DRAW_FRAMEBUFFER, framebuffer);
            int right = part.x() + part.width();
            int top = part.y() + part.height();
            GL30C.glBlitFramebuffer(part.x(), part.y(), right, top, part.x(), part.y(), right, top, what, GL11C.GL_NEAREST);
        }

        void release() {
            if (texture != 0) {
                FramebufferBinding.delete(framebuffer);
                GL11C.glDeleteTextures(texture);
                texture = 0;
                framebuffer = 0;
            }
        }
    }

    /**
     * The depth of a world as it is now, for shaders that draw over it.
     *
     * @param framebuffer with that depth
     * @param part        where on the screen that world is
     */
    void copySolidDepth(int framebuffer, WorldView.Part part) {
        solid.made().copy(framebuffer, part, GL11C.GL_DEPTH_BUFFER_BIT);
    }

    /**
     * The first world behind a portal in this frame: nothing is there yet, and what is outside its pixels is in front.
     *
     * @param solidToo the copy for shaders that draw over it, of which each world only fills its own part
     */
    void clearFar(boolean solidToo) {
        GlStateManager._depthMask(true);
        GlStateManager._stencilMask(0xFF);
        for (DepthBuffer depth : solidToo ? List.of(far, solid) : List.of(far)) {
            GlStateManager._glBindFramebuffer(GL30C.GL_FRAMEBUFFER, depth.made().framebuffer);
            GL30C.glClearBufferfi(GL30C.GL_DEPTH_STENCIL, 0, 0.0F, 0);
        }
        GlStateManager._depthMask(false);
    }

    /** The marks as they are now in the stencil of this framebuffer, the game's. */
    void copyMarks(int framebuffer, WorldView.Part part) {
        far.copy(framebuffer, part, GL11C.GL_STENCIL_BUFFER_BIT);
    }

    int farDepth() {
        return far.made().texture;
    }

    int farFramebuffer() {
        return far.framebuffer;
    }

    /**
     * The framebuffer over these targets.
     *
     * @param depthTexture the depth buffer to test against, or 0
     * @param layer        of a target with three dimensions
     */
    int framebuffer(List<String> outputs, int depthTexture, boolean stencil, int layer) {
        List<Integer> textures = new ArrayList<>(outputs.size());
        for (String output : outputs) {
            textures.add(targets.get(output).texture);
        }
        Key key = new Key(textures, depthTexture, layer);
        Integer known = framebuffers.get(key);
        if (known != null) {
            return known;
        }
        int framebuffer = GL30C.glGenFramebuffers();
        int status;
        try (BoundFramebuffer ignored = BoundFramebuffer.of(framebuffer)) {
            int[] buffers = new int[textures.size()];
            for (int i = 0; i < buffers.length; i++) {
                attach(targets.get(outputs.get(i)), i, textures.get(i), 0, layer);
                buffers[i] = GL30C.GL_COLOR_ATTACHMENT0 + i;
            }
            if (buffers.length == 0) {
                GL11C.glDrawBuffer(GL11C.GL_NONE);
                GL11C.glReadBuffer(GL11C.GL_NONE);
            } else {
                GL20C.glDrawBuffers(buffers);
            }
            if (depthTexture != 0) {
                GL30C.glFramebufferTexture2D(GL30C.GL_FRAMEBUFFER, stencil ? GL30C.GL_DEPTH_STENCIL_ATTACHMENT : GL30C.GL_DEPTH_ATTACHMENT,
                        GL11C.GL_TEXTURE_2D, depthTexture, 0);
            }
            status = GL30C.glCheckFramebufferStatus(GL30C.GL_FRAMEBUFFER);
        }
        if (status != GL30C.GL_FRAMEBUFFER_COMPLETE) {
            FramebufferBinding.delete(framebuffer);
            throw new IllegalStateException("the framebuffer for " + outputs + " is not complete: 0x" + Integer.toHexString(status));
        }
        framebuffers.put(key, framebuffer);
        return framebuffer;
    }

    /** The game's own depth buffer has been made again. */
    void forgetFramebuffers() {
        framebuffers.values().forEach(FramebufferBinding::delete);
        framebuffers.clear();
    }

    /** Whether a framebuffer has this depth buffer, and so keeps it alive. */
    boolean attached(int depthTexture) {
        return framebuffers.keySet().stream().anyMatch(key -> key.depth() == depthTexture);
    }

    /** Whether a pass over this target covers the screen's own pixels. */
    boolean fullSize(String target) {
        return target.equals(PackManifest.SCREEN) || targets.get(target).declared.fullSize();
    }

    /** Its size does not depend on the screen's: it is no picture of the screen. */
    boolean table(String target) {
        return !target.equals(PackManifest.SCREEN) && targets.get(target).declared.table();
    }

    /** 0 for one with two dimensions, and for the screen. */
    int layers(String target) {
        return target.equals(PackManifest.SCREEN) ? 0 : targets.get(target).declared.depth();
    }

    /** After a pass has drawn into these: the smaller versions of those that want them. */
    void makeMips(List<String> outputs) {
        for (String output : outputs) {
            Target target = targets.get(output);
            if (target != null && target.declared.mips() && !target.format.integer) {
                bind(target.unit, target.type, target.texture);
                GL30C.glGenerateMipmap(target.type);
                restoreUnit();
            }
        }
    }

    boolean keepsAny() {
        return targets.values().stream().anyMatch(t -> t.declared.keep());
    }

    int width(String target) {
        return targets.get(target).width;
    }

    int height(String target) {
        return targets.get(target).height;
    }

    long bytes() {
        long total = 0;
        for (Target target : targets.values()) {
            total += (long) target.width * target.height * Math.max(1, target.declared.depth()) * target.format.bytes * (target.declared.keep() ? 2 : 1);
        }
        return total;
    }

    private void release(boolean tables) {
        forgetFramebuffers();
        for (Target target : targets.values()) {
            if (target.declared.table() && !tables) {
                continue;
            }
            if (target.texture != 0) {
                GL11C.glDeleteTextures(target.texture);
                target.texture = 0;
            }
            if (target.previous != 0) {
                GL11C.glDeleteTextures(target.previous);
                target.previous = 0;
            }
        }
        solid.release();
        far.release();
    }

    @Override
    public void close() {
        unbindAll();
        release(true);
    }
}
