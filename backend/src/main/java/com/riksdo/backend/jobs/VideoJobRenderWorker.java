package com.riksdo.backend.jobs;

import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;

import java.util.UUID;

@Service
public class VideoJobRenderWorker {
    private final VideoJobRepository repository;
    private final LocalFfmpegRenderer renderer;

    public VideoJobRenderWorker(VideoJobRepository repository, LocalFfmpegRenderer renderer) {
        this.repository = repository;
        this.renderer = renderer;
    }

    @Async
    public void render(UUID id) {
        VideoJob job = repository.findById(id).orElse(null);
        if (job == null) return;
        try {
            job.markProcessing();
            repository.save(job);
            if ("IMAGE".equals(job.getSourceType())) {
                throw new IllegalArgumentException(
                        "Image rendering is not enabled yet; a secure image upload is required.");
            }
            renderer.render(job.getId(), job.getPrompt(), job.getLanguage());
            job.markCompleted("/api/v1/video-jobs/" + id + "/video");
        } catch (Exception error) {
            job.markFailed(error.getMessage());
        }
        repository.save(job);
    }
}
