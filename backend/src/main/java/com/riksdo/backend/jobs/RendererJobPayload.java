package com.riksdo.backend.jobs;
import java.util.UUID;
public record RendererJobPayload(UUID jobId, String prompt, String language, String sourceType) {
    public static RendererJobPayload from(VideoJob job) {
        return new RendererJobPayload(job.getId(), job.getPrompt(), job.getLanguage(), job.getSourceType());
    }
}