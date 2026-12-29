package com.NiceMan9018.AetherionCore.aetherion_core.shader.pack;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Shader storage buffers ({@code bufferObject.<index>}) as the loader reads them. */
class PackBuffersTest {
    private static PackBuffers parse(String text, Map<String, String> macros, Map<String, byte[]> files, List<String> warnings)
            throws Exception {
        return PackBuffers.parse(PackProperties.parse(text, Map.of(), warnings::add), macros, files::get, warnings::add);
    }

    /** Complementary Reimagined r5.10.1 with world-space reflections at coloured lighting 128. */
    @Test
    void readsComplementarysBuffers() throws Exception {
        List<String> warnings = new ArrayList<>();
        PackBuffers buffers = parse("""
                bufferObject.0 = 50855936
                bufferObject.3 = 5376
                """, Map.of(), Map.of(), warnings);
        assertTrue(warnings.isEmpty(), warnings::toString);
        assertEquals(List.of(0, 3), buffers.all().stream().map(PackBuffers.Buffer::index).toList());
        assertEquals(50855936L, buffers.byIndex(0).size(1920, 1080));
        assertEquals(5376L, buffers.byIndex(3).size(1920, 1080));
        assertNull(buffers.byIndex(3).content());
        assertEquals(50855936L + 5376L, buffers.totalBytes(1920, 1080));
    }

    @Test
    void relativeBuffersFollowTheScreen() throws Exception {
        List<String> warnings = new ArrayList<>();
        PackBuffers buffers = parse("bufferObject.1 = 16 true 0.5 0.25\n", Map.of(), Map.of(), warnings);
        PackBuffers.Buffer buffer = buffers.byIndex(1);
        assertTrue(buffer.relative());
        assertEquals(16L * 960 * 270, buffer.size(1920, 1080));
        assertEquals(16L * 427 * 120, buffer.size(855, 481), "floor of each side");
    }

    @Test
    void aFileGivesTheStartingBytes() throws Exception {
        List<String> warnings = new ArrayList<>();
        byte[] data = {1, 2, 3, 4};
        PackBuffers buffers = parse("""
                bufferObject.2 = 16 /data/start.bin
                bufferObject.4 = 2 data/start.bin
                bufferObject.5 = 8 missing.bin
                """, Map.of(), Map.of("data/start.bin", data), warnings);
        assertArrayEquals(data, buffers.byIndex(2).content());
        assertNull(buffers.byIndex(4).content(), "4 bytes do not fit in 2: zeros");
        assertNull(buffers.byIndex(5).content());
        assertEquals(2, warnings.size(), warnings::toString);
    }

    @Test
    void sizesAsMacrosAndBadLines() throws Exception {
        List<String> warnings = new ArrayList<>();
        PackBuffers buffers = parse("""
                bufferObject.0 = SIZE
                bufferObject.9 = 16
                bufferObject.x = 16
                bufferObject.1 = 0
                bufferObject.2 = lots
                bufferObject.3 = 16 true 0 1
                bufferObject.6 = 1 2 3
                """, Map.of("SIZE", "4096"), Map.of(), warnings);
        assertEquals(List.of(0), buffers.all().stream().map(PackBuffers.Buffer::index).toList());
        assertEquals(4096L, buffers.byIndex(0).size(1, 1));
        assertEquals(6, warnings.size(), warnings::toString);
    }

    @Test
    void theLoaderReadsBuffersAndTheirFiles(@TempDir Path pack) throws Exception {
        Path shaders = pack.resolve("shaders");
        Files.createDirectories(shaders.resolve("data"));
        Files.writeString(shaders.resolve("shaders.properties"), "bufferObject.0 = 64\nbufferObject.2 = 16 data/start.bin\n");
        Files.write(shaders.resolve("data/start.bin"), new byte[]{9, 8, 7});
        Files.writeString(shaders.resolve("final.vsh"), "#version 330 compatibility\nvoid main() { gl_Position = vec4(0.0); }\n");
        Files.writeString(shaders.resolve("final.fsh"), "#version 330 compatibility\nvoid main() { gl_FragData[0] = vec4(1.0); }\n");
        ShaderPack loaded = ShaderPackLoader.load(pack, PackEnvironment.standard(12101, 450, 450, "Windows 11",
                "NVIDIA Corporation", "NVIDIA GeForce RTX 4050 Laptop GPU/PCIe/SSE2"), Map.of());
        assertEquals(2, loaded.buffers().all().size());
        assertArrayEquals(new byte[]{9, 8, 7}, loaded.buffers().byIndex(2).content());
        assertFalse(loaded.buffers().byIndex(0).relative());
    }

    @Test
    void theFlagComesWithStorageBuffers() {
        PackEnvironment env = PackEnvironment.of(Map.of());
        assertFalse(env.propertiesDefines().containsKey("IRIS_FEATURE_SSBO"));
        assertTrue(env.withStorageBuffers().propertiesDefines().containsKey("IRIS_FEATURE_SSBO"));
        // In the programs only when the pack lists it.
        assertFalse(env.withStorageBuffers().defines().containsKey("IRIS_FEATURE_SSBO"));
        assertTrue(env.withStorageBuffers().forPack(List.of("SSBO")).defines().containsKey("IRIS_FEATURE_SSBO"));
    }
}
