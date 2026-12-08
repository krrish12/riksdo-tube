package com.riksdo.backend.jobs;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class LocalFfmpegRendererTest {
    @TempDir Path tempDir;

    @Test
    void rendersMp4FromTextPrompt() throws Exception {
        LocalFfmpegRenderer renderer = new LocalFfmpegRenderer("ffmpeg", tempDir.toString());
        Path output = renderer.render(UUID.randomUUID(),
            "A peaceful sunrise over the Indian countryside with birds flying", "English");

        assertTrue(Files.isRegularFile(output));
        assertTrue(Files.size(output) > 10_000);
        assertEquals("ftyp", new String(Files.readAllBytes(output), 4, 4,
            java.nio.charset.StandardCharsets.US_ASCII));
    }
}
