package com.riksdo.backend.jobs;

import jakarta.validation.Valid;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;
import java.nio.file.*;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/video-jobs")
public class VideoJobController {
    private final VideoJobService service;
    private final Path outputDir;

    public VideoJobController(VideoJobService service,
            @Value("${riksdo.renderer.output-dir:/tmp/riksdo-generated}") String outputDir) {
        this.service = service;
        this.outputDir = Paths.get(outputDir).toAbsolutePath().normalize();
    }

    @PostMapping
    @ResponseStatus(HttpStatus.ACCEPTED)
    public VideoJobResponse create(@Valid @RequestBody CreateVideoJobRequest request) {
        return service.create(request);
    }

    @GetMapping("/{jobId}")
    public VideoJobResponse get(@PathVariable UUID jobId) { return service.get(jobId); }

    @GetMapping("/{jobId}/video")
    public ResponseEntity<Resource> video(@PathVariable UUID jobId) {
        service.get(jobId);
        Path file = outputDir.resolve(jobId + ".mp4").normalize();
        if (!file.startsWith(outputDir) || !Files.isRegularFile(file)) {
            return ResponseEntity.notFound().build();
        }
        return ResponseEntity.ok()
            .contentType(MediaType.parseMediaType("video/mp4"))
            .contentLength(file.toFile().length())
            .header(HttpHeaders.CONTENT_DISPOSITION, "inline; filename=\"" + jobId + ".mp4\"")
            .body(new FileSystemResource(file));
    }
}
