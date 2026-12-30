package com.NiceMan9018.AetherionCore.aetherion_core.compat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class DriverMessagesTest {
    private final List<String> log = new ArrayList<>();
    private final DriverMessages messages = new DriverMessages(log::add);

    @Test
    void aReportNamesTheMostFrequentErrorsOnly() {
        messages.add(true, 1, "rare", () -> "A.a");
        for (int i = 0; i < 3; i++) {
            messages.add(true, 2, "often", () -> "B.b");
            messages.add(false, 3, "a hint, no error", () -> "C.c");
        }
        assertEquals(java.util.List.of("  3x error, first in B.b: often"), messages.frequent(1));
        assertEquals(2, messages.frequent(5).size());
    }

    @Test
    void aFloodBecomesAFewLines() {
        int written = 0;
        for (int i = 0; i < 514_253; i++) {
            written += messages.add(true, 1282, "GL_INVALID_OPERATION", () -> "TerrainGpu.drawRegion") ? 1 : 0;
        }
        assertEquals(DriverMessages.WRITTEN, written);
        assertEquals(5, log.size()); // at 10, 100, 1000, 10,000 and 100,000
        messages.summarise();
        messages.summarise(); // nothing new
        assertEquals(7, log.size());
        assertTrue(log.get(5).contains("514253 errors"));
        assertTrue(log.get(6).contains("514253x error, first in TerrainGpu.drawRegion: GL_INVALID_OPERATION"));
    }

    @Test
    void messagesWithChangingNumbersDoNotPileUp() {
        for (int i = 0; i < 10_000; i++) {
            messages.add(i % 2 == 0, 7, "buffer " + i, () -> "somewhere");
        }
        messages.summarise();
        assertTrue(log.size() < DriverMessages.MAX_KINDS + 20, () -> log.size() + " lines");
        assertTrue(log.stream().anyMatch(l -> l.contains("5000 errors")));
    }

    @Test
    void silentWithoutMessages() {
        messages.summarise();
        assertTrue(log.isEmpty());
    }
}
