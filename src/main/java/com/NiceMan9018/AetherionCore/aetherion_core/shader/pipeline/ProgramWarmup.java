package com.NiceMan9018.AetherionCore.aetherion_core.shader.pipeline;

import com.mojang.blaze3d.systems.RenderSystem;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;
import org.lwjgl.opengl.ARBParallelShaderCompile;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL20C;
import org.lwjgl.opengl.GL41C;
import org.lwjgl.opengl.KHRParallelShaderCompile;

/**
 * GL programs compiled before they are needed. A big pack takes seconds to compile the first time, so the
 * programs of the dimension behind a portal are compiled while the player is still on this side
 * ({@link #start}), by {@link CompileThread} or else by the driver's own threads; whoever builds a program later
 * asks {@link #take} first. Everything but {@link #text}, {@link #compile} and {@link #finish} is for the render thread.
 * Packs in Aetherion's own format prepare the programs of their draws here, too.
 */
public final class ProgramWarmup {
    /** @param type GL shader type */
    public record Stage(int type, String text) {
    }

    public record Attribute(int location, String name) {
    }

    public record Key(List<Stage> stages, List<Attribute> attributes) {
    }

    record Started(int program, int[] shaders) {
    }

    private static final Map<Key, Started> STARTED = new HashMap<>();
    /** Those {@link CompileThread} has. */
    private static final Map<Key, java.util.concurrent.CompletableFuture<CompileThread.Binary>> ELSEWHERE = new HashMap<>();
    private static final Map<Key, Integer> LOADED = new HashMap<>();
    private static final Map<Object, Object> TEXTS = new ConcurrentHashMap<>();
    private static boolean threadsSet;
    /** Programs that were ready when asked for (self-test). */
    static int taken;

    private ProgramWarmup() {
    }

    /**
     * The patched sources for {@code key}. What a worker made waits here for the render thread to use it, once:
     * a big pack's are hundreds of MB together.
     */
    @SuppressWarnings("unchecked")
    static <T> T text(Object key, Supplier<T> make) {
        if (RenderSystem.isOnRenderThread()) {
            Object known = TEXTS.remove(key);
            return known != null ? (T) known : make.get();
        }
        return (T) TEXTS.computeIfAbsent(key, k -> make.get());
    }

    /** Lets go of what was prepared and nobody took: programs under these keys, and all texts. */
    public static void drop(Iterable<Key> keys) {
        for (Key key : keys) {
            Started started = STARTED.remove(key);
            if (started != null) {
                release(started, true);
            }
            var elsewhere = ELSEWHERE.remove(key);
            if (elsewhere != null) {
                CompileThread.discard(elsewhere);
            }
            Integer loaded = LOADED.remove(key);
            if (loaded != null && loaded != 0) {
                GL20C.glDeleteProgram(loaded);
            }
        }
        TEXTS.clear();
    }

    /** Whether the driver compiles on its own threads and can be asked if it is done. */
    static boolean parallel() {
        if (CompileThread.available()) {
            return true;
        }
        var caps = GL.getCapabilities();
        return caps.GL_KHR_parallel_shader_compile || caps.GL_ARB_parallel_shader_compile;
    }

    public static void start(Key key) {
        if (STARTED.containsKey(key) || LOADED.containsKey(key) || ELSEWHERE.containsKey(key)) {
            return;
        }
        if (CompileThread.available()) {
            ELSEWHERE.put(key, CompileThread.submit(key));
            return;
        }
        STARTED.put(key, compile(key));
    }

    /** How many threads of its own the driver may compile on, for the current context. */
    static void driverThreads(int count) {
        if (GL.getCapabilities().GL_KHR_parallel_shader_compile) {
            KHRParallelShaderCompile.glMaxShaderCompilerThreadsKHR(count);
        } else if (GL.getCapabilities().GL_ARB_parallel_shader_compile) {
            ARBParallelShaderCompile.glMaxShaderCompilerThreadsARB(count);
        }
    }

    /** Starts to compile in the current context. */
    static Started compile(Key key) {
        if (!threadsSet && !CompileThread.isCurrent()) {
            threadsSet = true;
            driverThreads(-1); // as many as the driver likes
        }
        // No status is asked for here: that would wait for the compiler.
        int program = GL20C.glCreateProgram();
        if (CompileThread.isCurrent()) {
            GL41C.glProgramParameteri(program, GL41C.GL_PROGRAM_BINARY_RETRIEVABLE_HINT, GL20C.GL_TRUE);
        }
        int[] shaders = new int[key.stages.size()];
        for (int i = 0; i < shaders.length; i++) {
            Stage stage = key.stages.get(i);
            shaders[i] = GL20C.glCreateShader(stage.type);
            GL20C.glShaderSource(shaders[i], stage.text);
            GL20C.glCompileShader(shaders[i]);
            GL20C.glAttachShader(program, shaders[i]);
        }
        for (Attribute attribute : key.attributes) {
            GL20C.glBindAttribLocation(program, attribute.location, attribute.name);
        }
        GL20C.glLinkProgram(program);
        return new Started(program, shaders);
    }

    /** Makes the program of a key that is {@link #done} ready for {@link #take}, which else does it; about a millisecond. */
    static void load(Key key) {
        var elsewhere = ELSEWHERE.remove(key);
        if (elsewhere != null) {
            LOADED.put(key, CompileThread.load(elsewhere));
        }
    }

    /** Waits for it: the linked program, or 0 if that failed. */
    static int finish(Started started) {
        boolean linked = GL20C.glGetProgrami(started.program, GL20C.GL_LINK_STATUS) != 0;
        release(started, !linked);
        return linked ? started.program : 0;
    }

    /** Whether {@link #take} would not have to wait. */
    public static boolean done(Key key) {
        var elsewhere = ELSEWHERE.get(key);
        if (elsewhere != null) {
            return elsewhere.isDone();
        }
        Started started = STARTED.get(key);
        return started == null || !parallel()
                || GL20C.glGetProgrami(started.program, KHRParallelShaderCompile.GL_COMPLETION_STATUS_KHR) != 0;
    }

    /** The linked program, now the caller's, or 0: not started, or it failed (the caller compiles it again for the message). */
    public static int take(Key key) {
        load(key);
        Integer loaded = LOADED.remove(key);
        Started started = loaded == null ? STARTED.remove(key) : null;
        if (loaded == null && started == null) {
            return 0;
        }
        int program = loaded != null ? loaded : finish(started);
        taken += program != 0 ? 1 : 0;
        return program;
    }

    private static void release(Started started, boolean program) {
        for (int shader : started.shaders) {
            if (!program) {
                GL20C.glDetachShader(started.program, shader);
            }
            GL20C.glDeleteShader(shader);
        }
        if (program) {
            GL20C.glDeleteProgram(started.program);
        }
    }

    /** Another pack: what nobody took goes. */
    static void clear() {
        STARTED.values().forEach(started -> release(started, true));
        STARTED.clear();
        ELSEWHERE.values().forEach(CompileThread::discard);
        ELSEWHERE.clear();
        LOADED.values().stream().filter(program -> program != 0).forEach(GL20C::glDeleteProgram);
        LOADED.clear();
        TEXTS.clear();
    }
}
