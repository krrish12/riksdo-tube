package com.riksdo.backend.jobs;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;

import java.util.UUID;

@Service
public class VideoJobRenderWorker {
    private static final Logger log = LoggerFactory.getLogger(VideoJobRenderWorker.class);
    private final VideoJobRepository repository;
    private final LocalFfmpegRenderer renderer;

    public VideoJobRenderWorker(VideoJobRepository repository, LocalFfmpegRenderer renderer) {
        this.repository = repository;
        this.renderer = renderer;
    }

    @Async
    public void render(UUID id) {
        log.info("Video render worker started for jobId={}", id);
        VideoJob job = repository.findById(id).orElse(null);
        if (job == null) {
            log.warn("Video render job not found; jobId={}", id);
            return;
        }
        try {
            job.markProcessing();
            repository.save(job);
            log.info("Video render processing started; jobId={}, sourceType={}", id, job.getSourceType());
            if ("IMAGE".equals(job.getSourceType())) {
                throw new IllegalArgumentException(
                        "Image rendering is not enabled yet; a secure image upload is required.");
            }
            renderer.render(job.getId(), job.getPrompt(), job.getLanguage(), job.getDurationSeconds());
            job.markCompleted("/api/v1/video-jobs/" + id + "/video");
            repository.save(job);
            log.info("Video render completed successfully; jobId={}", id);
        } catch (Exception error) {
            if (error instanceof InterruptedException) Thread.currentThread().interrupt();
            log.error("Video render failed; jobId={}", id, error);
            job.markFailed(error.getMessage() == null ? error.getClass().getSimpleName() : error.getMessage());
            repository.save(job);
        }
    }
}
