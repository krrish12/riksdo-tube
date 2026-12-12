package com.riksdo.backend.compute;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.*;
import java.util.Map;
import java.util.UUID;

@Service
public class ComputeArtifactStorage {
    private static final long MAX_VIDEO_BYTES = 500L * 1024 * 1024;
    private final Path outputDir;

    public ComputeArtifactStorage(@Value("${RIKSDO_VIDEO_STORAGE_DIR:/tmp/riksdo-videos}") String outputDir) {
        this.outputDir = Paths.get(outputDir).toAbsolutePath().normalize();
    }

    public Map<String,Object> save(UUID jobId, InputStream input, long declaredSize) throws IOException {
        if (declaredSize <= 0) throw new IllegalArgumentException("Uploaded MP4 is empty.");
        if (declaredSize > MAX_VIDEO_BYTES) throw new IllegalArgumentException("Video exceeds 500 MB.");
        Files.createDirectories(outputDir);
        Path target = outputDir.resolve(jobId + ".mp4").normalize();
        if (!target.getParent().equals(outputDir)) throw new IllegalArgumentException("Invalid video file name.");

        Path temporary = Files.createTempFile(outputDir, jobId.toString(), ".upload");
        try {
            Files.copy(input, temporary, StandardCopyOption.REPLACE_EXISTING);
            long actualSize = Files.size(temporary);
            if (actualSize < 100) throw new IllegalArgumentException("Uploaded video is too small to be a valid MP4 file.");
            if (actualSize > MAX_VIDEO_BYTES) throw new IllegalArgumentException("Video exceeds 500 MB.");
            try (InputStream check = Files.newInputStream(temporary)) {
                byte[] header = check.readNBytes(8);
                if (header.length != 8 || header[4] != 'f' || header[5] != 't'
                        || header[6] != 'y' || header[7] != 'p') {
                    throw new IllegalArgumentException("Uploaded file is not a valid MP4 container.");
                }
            }
            try {
                Files.move(temporary, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException ex) {
                Files.move(temporary, target, StandardCopyOption.REPLACE_EXISTING);
            }
            return Map.of("artifact_path", target.toString(), "size_bytes", Files.size(target), "content_type", "video/mp4");
        } finally {
            Files.deleteIfExists(temporary);
        }
    }

    public Path resolve(UUID jobId) {
        Path path = outputDir.resolve(jobId + ".mp4").normalize();
        return path.getParent().equals(outputDir) && Files.isRegularFile(path) ? path : null;
    }
}
