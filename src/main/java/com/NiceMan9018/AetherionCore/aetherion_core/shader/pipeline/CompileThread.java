package com.NiceMan9018.AetherionCore.aetherion_core.shader.pipeline;

import com.mojang.logging.LogUtils;
import java.nio.ByteBuffer;
import java.nio.IntBuffer;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.LinkedBlockingQueue;
import javax.annotation.Nullable;
import net.minecraft.client.Minecraft;
import org.lwjgl.glfw.GLFW;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL11C;
import org.lwjgl.opengl.GL20C;
import org.lwjgl.opengl.GL41C;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;
import org.slf4j.Logger;

/**
 * Compiles programs on a thread with a GL context of its own. Even a driver that compiles on threads of its own
 * keeps the thread that asks busy for up to 20 ms a shader (NVIDIA: inside {@code glCompileShader}), so the game's
 * thread must not be the one that asks.
 * <p>
 * The context shares nothing with the game's: between contexts that share, the driver has one lock, and while this
 * thread waited for a program the game's thread stood still in calls as small as binding a texture, for up to half a
 * second. The finished programs go over as binaries ({@code glGetProgramBinary}), which take a millisecond or so to load.
 * <p>
 * The context belongs to a window that is never shown, and is current only while there is something to compile.
 */
final class CompileThread {
    private static final Logger LOGGER = LogUtils.getLogger();
    /** Off: programs are compiled on the render thread, as before. */
    private static final boolean ENABLED = !Boolean.getBoolean("aetherion.noCompileThread");

    /** A linked program as the driver stores it; {@code data} is freed by {@link #load} or {@link #discard}. */
    record Binary(int format, ByteBuffer data) {
    }

    /** How many programs are under way at once, each on a thread of the driver's; 1: only on this thread. */
    private static final int AT_ONCE = Math.max(1, Integer.getInteger("aetherion.compileAtOnce", 1));

    private record Job(ProgramWarmup.Key key, CompletableFuture<Binary> result) {
    }

    private static final LinkedBlockingQueue<Job> JOBS = new LinkedBlockingQueue<>();
    private static long window;
    private static boolean tried;
    private static volatile Thread thread;

    private CompileThread() {
    }

    /** Whether there is such a thread; the first call makes it, which takes up to 150 ms. Render thread. */
    static boolean available() {
        if (!tried) {
            tried = true;
            if (ENABLED && GL.getCapabilities().OpenGL41 && GL11C.glGetInteger(GL41C.GL_NUM_PROGRAM_BINARY_FORMATS) > 0) {
                open();
            }
        }
        return window != 0L;
    }

    static boolean isCurrent() {
        return Thread.currentThread() == thread;
    }

    private static void open() {
        long main = Minecraft.getInstance().getWindow().getWindow();
        long start = System.nanoTime();
        try {
            // The same kind of context as the game's, so that it takes the binaries.
            GLFW.glfwDefaultWindowHints();
            for (int hint : new int[] {GLFW.GLFW_CLIENT_API, GLFW.GLFW_CONTEXT_CREATION_API, GLFW.GLFW_CONTEXT_VERSION_MAJOR,
                    GLFW.GLFW_CONTEXT_VERSION_MINOR, GLFW.GLFW_OPENGL_PROFILE, GLFW.GLFW_OPENGL_FORWARD_COMPAT}) {
                GLFW.glfwWindowHint(hint, GLFW.glfwGetWindowAttrib(main, hint));
            }
            GLFW.glfwWindowHint(GLFW.GLFW_VISIBLE, GLFW.GLFW_FALSE);
            GLFW.glfwWindowHint(GLFW.GLFW_FOCUSED, GLFW.GLFW_FALSE);
            window = GLFW.glfwCreateWindow(16, 16, "Aetherion shader compiler", 0L, 0L);
        } finally {
            GLFW.glfwDefaultWindowHints();
        }
        if (window == 0L) {
            LOGGER.warn("No second GL context: shader programs are compiled on the render thread");
            return;
        }
        thread = new Thread(CompileThread::run, "Aetherion shader compiler");
        thread.setDaemon(true);
        thread.setPriority(Thread.NORM_PRIORITY - 1);
        thread.start();
        LOGGER.info("Shader programs are compiled ahead on a thread of their own ({} ms to set up)",
                (System.nanoTime() - start) / 1_000_000L);
    }

    /** @return the linked program, or null if it failed */
    static CompletableFuture<Binary> submit(ProgramWarmup.Key key) {
        CompletableFuture<Binary> result = new CompletableFuture<>();
        JOBS.add(new Job(key, result));
        return result;
    }

    /** The program in the game's context, or 0. Waits if it is not done. Render thread. */
    static int load(CompletableFuture<Binary> result) {
        Binary binary = result.join();
        if (binary == null) {
            return 0;
        }
        int program = GL20C.glCreateProgram();
        GL41C.glProgramBinary(program, binary.format, binary.data);
        MemoryUtil.memFree(binary.data);
        if (GL20C.glGetProgrami(program, GL20C.GL_LINK_STATUS) == 0) {
            GL20C.glDeleteProgram(program);
            return 0;
        }
        return program;
    }

    /** Frees a program nobody took. */
    static void discard(CompletableFuture<Binary> result) {
        if (!result.cancel(false) && result.join() != null) { // else the thread frees it, or never starts it
            MemoryUtil.memFree(result.join().data);
        }
    }

    @Nullable
    private static Binary read(int program) {
        if (program == 0) {
            return null;
        }
        try (MemoryStack stack = MemoryStack.stackPush()) {
            int size = GL20C.glGetProgrami(program, GL41C.GL_PROGRAM_BINARY_LENGTH);
            if (size <= 0) {
                return null;
            }
            ByteBuffer data = MemoryUtil.memAlloc(size);
            IntBuffer length = stack.mallocInt(1);
            IntBuffer format = stack.mallocInt(1);
            GL41C.glGetProgramBinary(program, length, format, data);
            data.limit(length.get(0));
            return new Binary(format.get(0), data);
        } finally {
            GL20C.glDeleteProgram(program);
        }
    }

    private static void run() {
        org.lwjgl.opengl.GLCapabilities capabilities = null;
        while (true) {
            List<Job> jobs = new ArrayList<>();
            try {
                jobs.add(JOBS.take());
                JOBS.drainTo(jobs, AT_ONCE - 1);
                GLFW.glfwMakeContextCurrent(window);
                if (capabilities == null) {
                    capabilities = GL.createCapabilities();
                    ProgramWarmup.driverThreads(AT_ONCE == 1 ? 0 : AT_ONCE);
                } else {
                    GL.setCapabilities(capabilities);
                }
                // All are started before the first is waited for: the driver works on several at once.
                List<ProgramWarmup.Started> started = new ArrayList<>();
                for (Job job : jobs) {
                    started.add(job.result.isCancelled() ? null : ProgramWarmup.compile(job.key));
                }
                for (int i = 0; i < jobs.size(); i++) {
                    if (started.get(i) == null) {
                        continue;
                    }
                    Binary binary = read(ProgramWarmup.finish(started.get(i)));
                    if (!jobs.get(i).result.complete(binary) && binary != null) {
                        MemoryUtil.memFree(binary.data);
                    }
                }
            } catch (InterruptedException e) {
                return;
            } catch (Throwable e) {
                LOGGER.error("Compiling ahead failed; the programs are compiled when they are needed", e);
                jobs.forEach(job -> job.result.complete(null));
            } finally {
                GL.setCapabilities(null);
                GLFW.glfwMakeContextCurrent(0L);
            }
        }
    }
}
