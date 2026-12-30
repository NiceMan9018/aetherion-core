package com.NiceMan9018.AetherionCore.aetherion_core.compat;

import com.mojang.logging.LogUtils;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.Supplier;
import javax.annotation.Nullable;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.event.GameShuttingDownEvent;
import org.lwjgl.opengl.KHRDebug;
import org.slf4j.Logger;

/**
 * Counts what the graphics driver complains about. Vanilla asks the driver for its messages and writes every single
 * one to the log: 514,253 of them, 135 MB, in five minutes on an Intel laptop (2026-12-30). Here the first few of
 * each kind are written as before, with the place in the code the first came from; the rest are only counted, with a
 * line at 100, 1000, 10,000... and a summary on leaving a world and the game. Costs nothing while the driver is silent.
 */
@EventBusSubscriber(modid = "aetherion_core", value = Dist.CLIENT)
public final class DriverMessages {
    /** Of each kind, written out in full. */
    static final int WRITTEN = 10;
    /** Drivers put changing numbers into some messages: from here on they count as one kind. */
    static final int MAX_KINDS = 64;

    private static final class Kind {
        final String text;
        final String place;
        final boolean error;
        long count;
        long summarised;

        Kind(String text, String place, boolean error) {
            this.text = text;
            this.place = place;
            this.error = error;
        }
    }

    private static final Logger LOGGER = LogUtils.getLogger();
    private static final DriverMessages INSTANCE = new DriverMessages(LOGGER::warn);

    private final Consumer<String> log;
    private final Map<String, Kind> kinds = new LinkedHashMap<>();
    private volatile long errors;

    DriverMessages(Consumer<String> log) {
        this.log = log;
    }

    /** From vanilla's callback, on whatever thread the driver uses. Returns whether vanilla should write it out. */
    public static boolean received(int type, int id, String message) {
        return INSTANCE.add(type == KHRDebug.GL_DEBUG_TYPE_ERROR, id, message, DriverMessages::place);
    }

    /** Errors since the start (other messages are not counted here). */
    public static long errors() {
        return INSTANCE.errors;
    }

    /** The errors that came most often, a line each, for a report. */
    public static java.util.List<String> mostFrequent(int most) {
        return INSTANCE.frequent(most);
    }

    synchronized java.util.List<String> frequent(int most) {
        return kinds.values().stream().filter(kind -> kind.error)
                .sorted(java.util.Comparator.comparingLong((Kind kind) -> kind.count).reversed())
                .limit(most).map(kind -> "  " + line(kind)).toList();
    }

    /** For F3: null while the driver has reported no error. */
    @Nullable
    public static String describe() {
        long n = INSTANCE.errors;
        return n == 0L ? null : String.format(java.util.Locale.ROOT, "Graphics driver: %,d errors (see the log)", n);
    }

    synchronized boolean add(boolean error, int id, String message, Supplier<String> place) {
        if (error) {
            errors++;
        }
        String key = id + message;
        Kind kind = kinds.get(key);
        if (kind == null && kinds.size() >= MAX_KINDS) {
            key = error ? "other errors" : "other messages";
            kind = kinds.get(key);
            message = key;
        }
        if (kind == null) {
            kind = new Kind(message.strip(), place.get(), error);
            kinds.put(key, kind);
        }
        kind.count++;
        if (kind.count == WRITTEN) {
            log.accept("The graphics driver keeps repeating a message; from now on it is only counted. " + line(kind));
        } else if (kind.count > WRITTEN && isPowerOfTen(kind.count)) {
            log.accept("Graphics driver message " + line(kind));
        }
        return kind.count <= WRITTEN;
    }

    /** Writes the counts if anything came since the last time. */
    synchronized void summarise() {
        boolean news = false;
        for (Kind kind : kinds.values()) {
            news |= kind.count != kind.summarised;
        }
        if (!news) {
            return;
        }
        log.accept("Graphics driver messages so far: " + errors + " errors, " + kinds.size() + " kinds of message");
        for (Kind kind : kinds.values()) {
            kind.summarised = kind.count;
            log.accept("  " + line(kind));
        }
    }

    private static String line(Kind kind) {
        return kind.count + "x " + (kind.error ? "error" : "message") + ", first in " + kind.place + ": " + kind.text;
    }

    private static boolean isPowerOfTen(long n) {
        while (n % 10L == 0L) {
            n /= 10L;
        }
        return n == 1L;
    }

    /** The innermost calls outside LWJGL; only right while the driver answers on the thread that called it. */
    private static String place() {
        if (!com.mojang.blaze3d.systems.RenderSystem.isOnRenderThread()) {
            return "an unknown place (the driver answered on a thread of its own)";
        }
        return StackWalker.getInstance().walk(frames -> frames
                .filter(f -> !f.getClassName().startsWith("org.lwjgl.") && !f.getClassName().startsWith("java.")
                        && !f.getClassName().equals(DriverMessages.class.getName())
                        && !f.getClassName().equals("com.mojang.blaze3d.platform.GlDebug"))
                .limit(4)
                .map(f -> f.getClassName().substring(f.getClassName().lastIndexOf('.') + 1) + "." + f.getMethodName())
                .collect(java.util.stream.Collectors.joining(" < ")));
    }

    @SubscribeEvent
    static void onLeave(ClientPlayerNetworkEvent.LoggingOut event) {
        INSTANCE.summarise();
    }

    @SubscribeEvent
    static void onShutdown(GameShuttingDownEvent event) {
        INSTANCE.summarise();
    }
}
