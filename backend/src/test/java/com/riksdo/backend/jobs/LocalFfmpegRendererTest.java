package com.riksdo.backend.jobs;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class LocalFfmpegRendererTest {
    @TempDir Path tempDir;

    @Test
    void rendersMp4FromTextPrompt() throws Exception {
        assumeTrue(commandAvailable("espeak-ng"), "eSpeak NG is required for the narrated renderer test");
        LocalFfmpegRenderer renderer = new LocalFfmpegRenderer("ffmpeg", tempDir.toString());
        Path output = renderer.render(UUID.randomUUID(),
            "A peaceful sunrise over the Indian countryside with birds flying", "English");

        assertTrue(Files.isRegularFile(output));
        assertTrue(Files.size(output) > 10_000);
        assertEquals("ftyp", new String(Files.readAllBytes(output), 4, 4,
            java.nio.charset.StandardCharsets.US_ASCII));
        Process probe = new ProcessBuilder("ffprobe", "-v", "error", "-select_streams", "a:0",
            "-show_entries", "stream=codec_type", "-of", "default=noprint_wrappers=1:nokey=1",
            output.toString()).start();
        String audioStream = new String(probe.getInputStream().readAllBytes(),
            java.nio.charset.StandardCharsets.UTF_8).trim();
        assertEquals(0, probe.waitFor());
        assertEquals("audio", audioStream, "The generated MP4 must contain a narration audio stream");
    }

    private boolean commandAvailable(String command) {
        try {
            Process process = new ProcessBuilder(command, "--version").redirectErrorStream(true).start();
            return process.waitFor() == 0;
        } catch (Exception ignored) {
            return false;
        }
    }
}
