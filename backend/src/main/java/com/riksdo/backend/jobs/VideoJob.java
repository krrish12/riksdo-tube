package com.riksdo.backend.jobs;

import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "video_jobs")
public class VideoJob {
    @Id private UUID id;
    @Column(nullable = false, length = 4000) private String prompt;
    @Column(nullable = false, length = 40) private String language;
    @Column(nullable = false, length = 20) private String sourceType;
    @Column(length = 2048) private String imageUrl;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20) private VideoJobStatus status;
    @Column(nullable = false) private Instant createdAt;
    @Column(length = 2048) private String videoUrl;
    @Column(length = 1000) private String errorMessage;

    protected VideoJob() {}
    public VideoJob(String prompt, String language, String sourceType, String imageUrl) {
        this.id = UUID.randomUUID(); this.prompt = prompt; this.language = language;
        this.sourceType = sourceType; this.imageUrl = imageUrl;
        this.status = VideoJobStatus.QUEUED; this.createdAt = Instant.now();
    }
    public void markProcessing() {
        if (status != VideoJobStatus.QUEUED) throw new IllegalStateException("Only queued jobs can be claimed");
        status = VideoJobStatus.PROCESSING; errorMessage = null;
    }
    public void markCompleted(String outputUrl) {
        if (status != VideoJobStatus.PROCESSING) throw new IllegalStateException("Only processing jobs can be completed");
        this.outputUrl = outputUrl; this.errorMessage = null; this.status = VideoJobStatus.COMPLETED; this.completedAt = Instant.now();
    }
    public void markFailed(String message) {
        if (status != VideoJobStatus.PROCESSING) throw new IllegalStateException("Only processing jobs can fail");
        this.errorMessage = message == null || message.isBlank() ? "Local renderer failed" : message.substring(0, Math.min(message.length(), 1000));
        this.status = VideoJobStatus.FAILED; this.completedAt = Instant.now();
    }

    public void markProcessing() { this.status = VideoJobStatus.PROCESSING; this.errorMessage = null; }
    public void markCompleted(String videoUrl) { this.status = VideoJobStatus.COMPLETED; this.videoUrl = videoUrl; }
    public void markFailed(String message) {
        this.status = VideoJobStatus.FAILED;
        this.errorMessage = message == null ? "Video rendering failed" : message.substring(0, Math.min(message.length(), 1000));
    }

    public UUID getId() { return id; }
    public String getPrompt() { return prompt; }
    public String getLanguage() { return language; }
    public String getSourceType() { return sourceType; }
    public String getImageUrl() { return imageUrl; }
    public VideoJobStatus getStatus() { return status; }
    public Instant getCreatedAt() { return createdAt; }
    public String getVideoUrl() { return videoUrl; }
    public String getErrorMessage() { return errorMessage; }
}
