package com.NiceMan9018.AetherionCore.early;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

class DriverRecognitionTest {
    @Test
    void readsItsLineOfTheConfig() {
        assertTrue(DriverRecognition.turnedOff(List.of("#nvidiaMinecraftProfile = true", "nvidiaMinecraftProfile = false")));
        assertTrue(DriverRecognition.turnedOff(List.of("  nvidiaMinecraftProfile=false # mine")));
        assertFalse(DriverRecognition.turnedOff(List.of("#nvidiaMinecraftProfile = false", "nvidiaMinecraftProfile = true")));
        assertFalse(DriverRecognition.turnedOff(List.of()));
    }

    @Test
    void neverWritesPastTheOriginal() {
        int length = DriverRecognition.REPLACEMENT.length() + 1;
        assertTrue(DriverRecognition.fits(length * 2, length));
        assertFalse(DriverRecognition.fits(length * 2 - 2, length));
        assertFalse(DriverRecognition.fits(length * 2, length - 1));
    }

    @Test
    void theDriverSeesTheClassAsAWordOfItsOwn() {
        assertTrue((" " + DriverRecognition.REPLACEMENT + " ").contains(" net.minecraft.client.main.Main "));
    }

    @Test
    void leavesServersAlone() {
        assertTrue(DriverRecognition.isServer(new String[] {"--launchTarget", "forgeserver"}));
        assertFalse(DriverRecognition.isServer(new String[] {"--launchTarget", "forgeclient"}));
        assertFalse(DriverRecognition.isServer(new String[0]));
    }
}
