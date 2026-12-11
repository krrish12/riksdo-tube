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
    private final Path outputDir;

    public ComputeArtifactStorage(@Value("${RIKSDO_VIDEO_STORAGE_DIR:/tmp/riksdo-videos}") String outputDir) {
        this.outputDir = Paths.get(outputDir).toAbsolutePath().normalize();
    }

    public Map<String,Object> save(UUID jobId, InputStream input, long size) throws IOException {
        if (size <= 0) throw new IllegalArgumentException("Uploaded MP4 is empty.");
        if (size > 500L * 1024 * 1024) throw new IllegalArgumentException("Video exceeds 500 MB.");
        Files.createDirectories(outputDir);
        Path target = outputDir.resolve(jobId + ".mp4").normalize();
        if (!target.getParent().equals(outputDir)) throw new IllegalArgumentException("Invalid video file name.");
        Files.copy(input, target, StandardCopyOption.REPLACE_EXISTING);
        if (Files.size(target) < 100) {
            Files.deleteIfExists(target);
            throw new IllegalArgumentException("Uploaded video is not a valid MP4 file.");
        }
        return Map.of("artifact_path", target.toString(), "size_bytes", Files.size(target), "content_type", "video/mp4");
    }

    public Path resolve(UUID jobId) {
        Path path = outputDir.resolve(jobId + ".mp4").normalize();
        return path.getParent().equals(outputDir) && Files.isRegularFile(path) ? path : null;
    }
}
