package com.NiceMan9018.AetherionCore.early;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

class DriverRecognitionTest {
    @Test
    void readsItsLineOfTheConfig() {
        assertTrue(DriverRecognition.turnedOff(List.of("#nvidiaMinecraftProfile = true", "nvidiaMinecraftProfile = false"), DriverRecognition.OPTION));
        assertTrue(DriverRecognition.turnedOff(List.of("  nvidiaMinecraftProfile=false # mine"), DriverRecognition.OPTION));
        assertFalse(DriverRecognition.turnedOff(List.of("#nvidiaMinecraftProfile = false", "nvidiaMinecraftProfile = true"), DriverRecognition.OPTION));
        assertFalse(DriverRecognition.turnedOff(List.of(), DriverRecognition.OPTION));
    }

    @Test
    void neverWritesPastTheOriginal() {
        int length = DriverRecognition.REPLACEMENT.length() + 1;
        assertTrue(DriverRecognition.fits(DriverRecognition.REPLACEMENT, length * 2, length));
        assertFalse(DriverRecognition.fits(DriverRecognition.REPLACEMENT, length * 2 - 2, length));
        assertFalse(DriverRecognition.fits(DriverRecognition.REPLACEMENT, length * 2, length - 1));
    }

    @Test
    void theDriverSeesTheClassAsAWordOfItsOwn() {
        assertTrue((" " + DriverRecognition.REPLACEMENT + " ").contains(" net.minecraft.client.main.Main "));
    }

    @Test
    void theAmdDriverSeesNothingOfTheGame() {
        assertFalse(DriverRecognition.AMD_REPLACEMENT.toLowerCase(java.util.Locale.ROOT).contains("minecraft"));
        assertFalse(DriverRecognition.REPLACEMENT.contains("/.minecraft") || DriverRecognition.REPLACEMENT.contains("\\.minecraft"));
        assertTrue(DriverRecognition.turnedOff(List.of("hideMinecraftFromAmdDriver = false"), DriverRecognition.AMD_OPTION));
        assertFalse(DriverRecognition.turnedOff(List.of("nvidiaMinecraftProfile = false"), DriverRecognition.AMD_OPTION));
    }

    @Test
    void leavesServersAlone() {
        assertTrue(DriverRecognition.isServer(new String[] {"--launchTarget", "forgeserver"}));
        assertFalse(DriverRecognition.isServer(new String[] {"--launchTarget", "forgeclient"}));
        assertFalse(DriverRecognition.isServer(new String[0]));
    }
}
