package com.riksdo.backend.jobs;

import java.time.Instant;
import java.util.UUID;

public record VideoJobResponse(
    UUID jobId, String status, String prompt, String language, String sourceType,
    Instant createdAt, int durationSeconds, String videoUrl, String errorMessage
) {
    public static VideoJobResponse from(VideoJob job) {
        return new VideoJobResponse(job.getId(), job.getStatus().name(), job.getPrompt(),
            job.getLanguage(), job.getSourceType(), job.getCreatedAt(), job.getDurationSeconds(),
            job.getVideoUrl(), job.getErrorMessage());
    }
}
