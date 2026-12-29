package com.NiceMan9018.AetherionCore.early;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;
import net.neoforged.fml.loading.FMLPaths;
import net.neoforged.neoforgespi.earlywindow.GraphicsBootstrapper;
import org.lwjgl.system.APIUtil;
import org.lwjgl.system.JNI;
import org.lwjgl.system.MemoryUtil;
import org.lwjgl.system.SharedLibrary;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Lets the NVIDIA driver on Windows recognise the game as Minecraft. The driver looks for vanilla's main
 * class on the process's command line and then presents frames through a faster path; NeoForge starts
 * through a class of its own, so without this frames cannot leave faster than about 780 a second at 1080p
 * (RTX 4050 Laptop, 2026-12-24).
 *
 * <p>Runs just before the window opens. It overwrites the text the Windows calls {@code GetCommandLineW/A}
 * return, in place and never longer than it was; the game puts the original back once its window exists
 * ({@code DriverProfile} in the mod). Nothing on disk changes. This class is loaded in ModLauncher's service
 * layer, apart from the mod, so the two talk through system properties only.
 */
public final class DriverRecognition implements GraphicsBootstrapper {
    /** A {@link Runnable} that restores the command line. */
    public static final String RESTORE_KEY = "aetherion.early.restoreCommandLine";
    /** What was done, for the log and the self-test. */
    public static final String STATUS_KEY = "aetherion.early.driverStatus";
    static final String MINECRAFT = "net.minecraft.client.main.Main";
    static final String REPLACEMENT = "aetherion / " + MINECRAFT + " /";
    private static final String OPTION = "nvidiaMinecraftProfile";
    private static final Logger LOGGER = LoggerFactory.getLogger("Aetherion-Early");

    @Override
    public String name() {
        return "aetherion_driver_recognition";
    }

    @Override
    public void bootstrap(String[] arguments) {
        String status;
        try {
            status = apply(arguments);
        } catch (Throwable e) {
            // Only speed is at stake: the game must start whatever happens here.
            LOGGER.warn("Could not let the NVIDIA driver recognise the game", e);
            status = "failed: " + e;
        }
        System.setProperty(STATUS_KEY, status);
        LOGGER.info("NVIDIA driver recognition: {}", status);
    }

    private static String apply(String[] arguments) throws Exception {
        if (!System.getProperty("os.name", "").toLowerCase(Locale.ROOT).startsWith("windows")) {
            return "not Windows";
        }
        if (isServer(arguments)) {
            return "not a client";
        }
        String root = System.getenv("SystemRoot");
        if (root == null || !Files.exists(Path.of(root, "System32", "nvapi64.dll"))) {
            return "no NVIDIA driver";
        }
        Path config = FMLPaths.CONFIGDIR.get().resolve("aetherion_core-client.toml");
        if (Files.exists(config) && turnedOff(Files.readAllLines(config, StandardCharsets.UTF_8))) {
            return "off in the config";
        }
        ModuleLayer layer = DriverRecognition.class.getModule().getLayer();
        if (layer != null && layer.findModule("sodium_service").isPresent()) {
            return "left to Sodium"; // the two do not run together: this only keeps out of its way until NeoForge says so
        }

        SharedLibrary kernel = APIUtil.apiCreateLibrary("kernel32");
        long wide = JNI.callP(kernel.getFunctionAddress("GetCommandLineW"));
        long narrow = JNI.callP(kernel.getFunctionAddress("GetCommandLineA"));
        if (wide == 0L || narrow == 0L) {
            return "failed: no command line";
        }
        int wideBytes = 2;
        while (MemoryUtil.memGetShort(wide + wideBytes - 2) != 0) {
            wideBytes += 2;
        }
        int narrowBytes = 1;
        while (MemoryUtil.memGetByte(narrow + narrowBytes - 1) != 0) {
            narrowBytes++;
        }
        if ((" " + MemoryUtil.memUTF16(wide) + " ").contains(" " + MINECRAFT + " ")) {
            return "recognised already";
        }
        if (!fits(wideBytes, narrowBytes)) {
            return "failed: the command line is too short";
        }
        // Kept outside the Java heap, whole: put back byte for byte.
        int wideSize = wideBytes;
        int narrowSize = narrowBytes;
        long savedWide = MemoryUtil.nmemAllocChecked(wideBytes);
        long savedNarrow = MemoryUtil.nmemAllocChecked(narrowBytes);
        MemoryUtil.memCopy(wide, savedWide, wideBytes);
        MemoryUtil.memCopy(narrow, savedNarrow, narrowBytes);
        Runnable restore = new Runnable() {
            private boolean done;

            @Override
            public synchronized void run() {
                if (!done) {
                    done = true;
                    MemoryUtil.memCopy(savedWide, wide, wideSize);
                    MemoryUtil.memCopy(savedNarrow, narrow, narrowSize);
                    MemoryUtil.nmemFree(savedWide);
                    MemoryUtil.nmemFree(savedNarrow);
                }
            }
        };
        System.getProperties().put(RESTORE_KEY, restore);
        for (int i = 0; i <= REPLACEMENT.length(); i++) {
            char c = i < REPLACEMENT.length() ? REPLACEMENT.charAt(i) : 0;
            MemoryUtil.memPutShort(wide + 2L * i, (short) c);
            MemoryUtil.memPutByte(narrow + i, (byte) c);
        }
        return "applied";
    }

    /** Whether the replacement and its terminator fit in both buffers (sizes with terminator). */
    static boolean fits(int wideBytes, int narrowBytes) {
        return wideBytes >= (REPLACEMENT.length() + 1) * 2 && narrowBytes >= REPLACEMENT.length() + 1;
    }

    static boolean isServer(String[] arguments) {
        for (int i = 0; i + 1 < arguments.length; i++) {
            if (arguments[i].equals("--launchTarget")) {
                return arguments[i + 1].contains("server");
            }
        }
        return false;
    }

    /** The mod's config is not loaded this early, so its one line is read here. */
    static boolean turnedOff(List<String> config) {
        Pattern off = Pattern.compile("\\s*" + OPTION + "\\s*=\\s*false\\s*(#.*)?");
        return config.stream().anyMatch(line -> off.matcher(line).matches());
    }
}
