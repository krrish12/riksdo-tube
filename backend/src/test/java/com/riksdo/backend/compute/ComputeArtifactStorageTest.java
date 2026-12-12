package com.riksdo.backend.compute;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayInputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class ComputeArtifactStorageTest {
    @TempDir
    Path tempDir;

    private ComputeArtifactStorage storage() {
        return new ComputeArtifactStorage(tempDir.toString());
    }

    private byte[] validMp4() {
        byte[] bytes = new byte[256];
        bytes[3] = 24;
        bytes[4] = 'f';
        bytes[5] = 't';
        bytes[6] = 'y';
        bytes[7] = 'p';
        return bytes;
    }

    @Test
    void storesValidMp4AndResolvesIt() throws Exception {
        UUID jobId = UUID.randomUUID();
        var result = storage().save(jobId, new ByteArrayInputStream(validMp4()), 256);

        Path saved = storage().resolve(jobId);
        assertNotNull(saved);
        assertTrue(Files.isRegularFile(saved));
        assertEquals(256L, result.get("size_bytes"));
        assertEquals("video/mp4", result.get("content_type"));
    }

    @Test
    void rejectsNonMp4AndLeavesNoArtifact() {
        UUID jobId = UUID.randomUUID();
        byte[] invalid = new byte[256];
        assertThrows(IllegalArgumentException.class,
                () -> storage().save(jobId, new ByteArrayInputStream(invalid), invalid.length));
        assertNull(storage().resolve(jobId));
    }

    @Test
    void rejectsTooSmallFileAndLeavesNoArtifact() {
        UUID jobId = UUID.randomUUID();
        byte[] tiny = new byte[32];
        assertThrows(IllegalArgumentException.class,
                () -> storage().save(jobId, new ByteArrayInputStream(tiny), tiny.length));
        assertNull(storage().resolve(jobId));
    }

    @Test
    void rejectsDeclaredSizeMismatchAboveLimit() {
        UUID jobId = UUID.randomUUID();
        assertThrows(IllegalArgumentException.class,
                () -> storage().save(jobId, new ByteArrayInputStream(validMp4()), 500L * 1024 * 1024 + 1));
        assertNull(storage().resolve(jobId));
    }
}
