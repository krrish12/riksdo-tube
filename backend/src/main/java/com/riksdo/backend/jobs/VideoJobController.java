package com.riksdo.backend.jobs;

import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/video-jobs")
public class VideoJobController {
    private final VideoJobService service;

    public VideoJobController(VideoJobService service) { this.service = service; }

    @PostMapping
    @ResponseStatus(HttpStatus.ACCEPTED)
    public VideoJobResponse create(@Valid @RequestBody CreateVideoJobRequest request) {
        return service.create(request);
    }

    @GetMapping
    public List<VideoJobResponse> recent() { return service.getRecent(); }

    @GetMapping("/{jobId}")
    public VideoJobResponse get(@PathVariable UUID jobId) { return service.get(jobId); }
}