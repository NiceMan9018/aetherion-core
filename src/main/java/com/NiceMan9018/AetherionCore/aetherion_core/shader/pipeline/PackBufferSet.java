package com.NiceMan9018.AetherionCore.aetherion_core.shader.pipeline;

import com.NiceMan9018.AetherionCore.aetherion_core.shader.pack.PackBuffers;
import com.mojang.logging.LogUtils;
import java.nio.ByteBuffer;
import javax.annotation.Nullable;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL11C;
import org.lwjgl.opengl.GL15C;
import org.lwjgl.opengl.GL30C;
import org.lwjgl.opengl.GL32C;
import org.lwjgl.opengl.GL42C;
import org.lwjgl.opengl.GL43C;
import org.lwjgl.system.MemoryUtil;
import org.slf4j.Logger;

/**
 * The GL side of a pack's {@link PackBuffers} (shader storage buffers): one buffer per declared index,
 * made when the pipeline is built, starting as zeros (or the declared file's bytes), never cleared
 * by the loader, and made again at the new size when a screen-relative buffer's screen changes.
 * Bound at its index ({@code glBindBufferBase}) at the start of each frame and before each
 * full-screen pass (other mods may bind storage buffers while the world draws). Needs GL 4.3
 * ({@link #supported}). Render thread only.
 */
final class PackBufferSet implements AutoCloseable {
    private static final Logger LOGGER = LogUtils.getLogger();
    static final PackBufferSet NONE = new PackBufferSet();
    /** What a pass must see of the passes before it: storage buffer and image writes, and texel fetches of images. */
    static final int BARRIERS = GL43C.GL_SHADER_STORAGE_BARRIER_BIT | GL42C.GL_SHADER_IMAGE_ACCESS_BARRIER_BIT
            | GL42C.GL_TEXTURE_FETCH_BARRIER_BIT;

    private final PackBuffers declared;
    private final String packName;
    private final int[] ids;
    private final long[] sizes;
    private int screenWidth = -1;
    private int screenHeight = -1;
    /** Times the buffers were bound (self-test). */
    int binds;
    /** Why the buffers were not made (not enough video memory), or null. */
    @Nullable
    private String refusal;
    private boolean toldUser;

    /** Video memory kept free when deciding whether a pack's buffers fit (SB.3). */
    static final long RESERVE_BYTES = 256L << 20;
    private static int liveBuffers;
    private static long liveBytes;
    /** Self-test: the last refusal of any set, or null. */
    @Nullable
    static volatile String lastRefusal;

    private PackBufferSet() {
        declared = PackBuffers.NONE;
        packName = "";
        ids = new int[0];
        sizes = new long[0];
    }

    PackBufferSet(PackBuffers buffers, String packName) {
        declared = buffers;
        this.packName = packName;
        ids = new int[buffers.all().size()];
        sizes = new long[ids.length];
    }

    /** Whether this context has shader storage buffers (GL 4.3). */
    static boolean supported() {
        return GL.getCapabilities().OpenGL43;
    }

    boolean isEmpty() {
        return ids.length == 0;
    }

    PackBuffers declared() {
        return declared;
    }

    /**
     * (Re)makes the buffers for this screen size: all the first time, the relative ones when it changed.
     * SB.3: all or none. When the driver says the buffers would not fit in free video memory (keeping
     * {@link #RESERVE_BYTES}), or one cannot be made, none are kept, the log and a toast say why, and the
     * pack runs without them (its programs then read an unbound buffer, as before storage buffers existed).
     */
    void resize(int width, int height) {
        if (width == screenWidth && height == screenHeight) {
            return;
        }
        boolean first = screenWidth < 0;
        screenWidth = width;
        screenHeight = height;
        if (refusal != null) {
            return; // refused once for this pack load: not tried again on every resize
        }
        long needed = 0L;
        long freed = 0L;
        for (int i = 0; i < ids.length; i++) {
            PackBuffers.Buffer buffer = declared.all().get(i);
            if (first || buffer.relative()) {
                needed += Math.max(0L, buffer.size(width, height));
                freed += sizes[i];
            }
        }
        long available = VideoMemory.availableBytes();
        if (available >= 0L && needed > available + freed - RESERVE_BYTES) {
            refuse(String.format(java.util.Locale.ROOT, "its storage buffers need %d MiB of video memory, %d MiB is free"
                    + " (%d MiB kept spare)", needed >> 20, Math.max(0L, available + freed) >> 20, RESERVE_BYTES >> 20), needed,
                    Math.max(0L, available + freed));
            return;
        }
        long limit = GL32C.glGetInteger64(GL43C.GL_MAX_SHADER_STORAGE_BLOCK_SIZE);
        int previous = GL11C.glGetInteger(GL43C.GL_SHADER_STORAGE_BUFFER_BINDING);
        for (int i = 0; i < ids.length; i++) {
            PackBuffers.Buffer buffer = declared.all().get(i);
            if (!first && !buffer.relative()) {
                continue;
            }
            delete(i);
            if (!create(i, buffer, width, height)) {
                GL15C.glBindBuffer(GL43C.GL_SHADER_STORAGE_BUFFER, previous);
                refuse(String.format(java.util.Locale.ROOT, "buffer %d (%d MiB) could not be made: out of video memory",
                        buffer.index(), buffer.size(width, height) >> 20), needed, available);
                return;
            }
            if (limit > 0L && sizes[i] > limit) {
                LOGGER.warn("[{}] buffer {} is {} MiB, more than this driver lets a shader read as one block ({} MiB)",
                        packName, buffer.index(), sizes[i] >> 20, limit >> 20);
            }
        }
        GL15C.glBindBuffer(GL43C.GL_SHADER_STORAGE_BUFFER, previous);
    }

    /** Gives back every buffer and records why; tells the player once per pack load. */
    private void refuse(String reason, long needed, long available) {
        for (int i = 0; i < ids.length; i++) {
            delete(i);
        }
        refusal = reason;
        lastRefusal = reason;
        LOGGER.error("[{}] storage buffers not made: {}; the pack runs without them, so the effects that use them"
                + " (Complementary: world-space reflections) do not work. Lower the pack's settings to need less.", packName, reason);
        if (!toldUser) {
            toldUser = true;
            net.minecraft.client.Minecraft minecraft = net.minecraft.client.Minecraft.getInstance();
            net.minecraft.client.gui.components.toasts.SystemToast.addOrUpdate(minecraft.getToasts(),
                    net.minecraft.client.gui.components.toasts.SystemToast.SystemToastId.PERIODIC_NOTIFICATION,
                    net.minecraft.network.chat.Component.translatable("aetherion_core.toast.pack_buffers.title"),
                    net.minecraft.network.chat.Component.translatable("aetherion_core.toast.pack_buffers",
                            packName, needed >> 20, available >> 20));
        }
    }

    /** Why the buffers were not made, or null. */
    @Nullable
    String refusal() {
        return refusal;
    }

    private void delete(int i) {
        if (ids[i] != 0) {
            GL30C.glBindBufferBase(GL43C.GL_SHADER_STORAGE_BUFFER, declared.all().get(i).index(), 0);
            GL15C.glDeleteBuffers(ids[i]);
            liveBuffers--;
            liveBytes -= sizes[i];
            ids[i] = 0;
            sizes[i] = 0;
        }
    }

    /** Buffers of every set not yet given back (a leak check). */
    static int liveBuffers() {
        return liveBuffers;
    }

    /** Bytes of every set not yet given back. */
    static long liveBytes() {
        return liveBytes;
    }

    /** Makes one buffer; false if the driver ran out of memory. */
    private boolean create(int i, PackBuffers.Buffer buffer, int width, int height) {
        long size = buffer.size(width, height);
        if (size <= 0) {
            return true; // a relative buffer on a screen too small for it
        }
        while (GL11C.glGetError() != GL11C.GL_NO_ERROR) {
            // earlier errors are not this buffer's
        }
        int id = GL15C.glGenBuffers();
        GL15C.glBindBuffer(GL43C.GL_SHADER_STORAGE_BUFFER, id);
        GL15C.glBufferData(GL43C.GL_SHADER_STORAGE_BUFFER, size, GL15C.GL_DYNAMIC_COPY);
        if (GL11C.glGetError() == GL11C.GL_OUT_OF_MEMORY) {
            GL15C.glDeleteBuffers(id);
            return false;
        }
        // Fresh storage is undefined: start from zero, as the pack expects, then the file's bytes.
        GL43C.glClearBufferData(GL43C.GL_SHADER_STORAGE_BUFFER, GL30C.GL_R8UI, GL30C.GL_RED_INTEGER, GL11C.GL_UNSIGNED_BYTE,
                (ByteBuffer) null);
        byte[] content = buffer.content();
        if (content != null && content.length > 0) {
            ByteBuffer data = MemoryUtil.memAlloc(content.length);
            try {
                data.put(content).flip();
                GL15C.glBufferSubData(GL43C.GL_SHADER_STORAGE_BUFFER, 0, data);
            } finally {
                MemoryUtil.memFree(data);
            }
        }
        ids[i] = id;
        sizes[i] = size;
        liveBuffers++;
        liveBytes += size;
        return true;
    }

    /** Binds every buffer at its index. */
    void bindAll() {
        for (int i = 0; i < ids.length; i++) {
            GL30C.glBindBufferBase(GL43C.GL_SHADER_STORAGE_BUFFER, declared.all().get(i).index(), ids[i]);
        }
        binds++;
    }

    int buffer(int index) {
        for (int i = 0; i < ids.length; i++) {
            if (declared.all().get(i).index() == index) {
                return ids[i];
            }
        }
        return 0;
    }

    /** Buffers made. */
    int created() {
        int n = 0;
        for (int id : ids) {
            if (id != 0) {
                n++;
            }
        }
        return n;
    }

    /** Size of the buffer at this index as made, 0 if none. */
    long size(int index) {
        for (int i = 0; i < ids.length; i++) {
            if (declared.all().get(i).index() == index) {
                return sizes[i];
            }
        }
        return 0;
    }

    /** Bytes the buffers take. */
    long bytes() {
        long total = 0;
        for (long size : sizes) {
            total += size;
        }
        return total;
    }

    /** Self-test: the first {@code count} unsigned ints of the buffer at this index; null if there is none. */
    @Nullable
    int[] readUints(int index, int count) {
        int id = buffer(index);
        if (id == 0) {
            return null;
        }
        GL42C.glMemoryBarrier(GL42C.GL_BUFFER_UPDATE_BARRIER_BIT);
        int n = (int) Math.min(count, size(index) / 4);
        int[] out = new int[n];
        int previous = GL11C.glGetInteger(GL43C.GL_SHADER_STORAGE_BUFFER_BINDING);
        GL15C.glBindBuffer(GL43C.GL_SHADER_STORAGE_BUFFER, id);
        GL15C.glGetBufferSubData(GL43C.GL_SHADER_STORAGE_BUFFER, 0, out);
        GL15C.glBindBuffer(GL43C.GL_SHADER_STORAGE_BUFFER, previous);
        return out;
    }

    @Override
    public void close() {
        for (int i = 0; i < ids.length; i++) {
            delete(i);
        }
    }
}
