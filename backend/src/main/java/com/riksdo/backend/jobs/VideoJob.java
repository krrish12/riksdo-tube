package com.riksdo.backend.jobs;

import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "video_jobs")
public class VideoJob {
    @Id private UUID id;
    @Column(name = "owner_id") private UUID ownerId;
    @Column(nullable = false, length = 4000) private String prompt;
    @Column(nullable = false, length = 40) private String language;
    @Column(nullable = false, length = 20) private String sourceType;
    @Column(length = 2048) private String imageUrl;
    @Column(nullable = false) private int durationSeconds;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20) private VideoJobStatus status;
    @Column(nullable = false) private Instant createdAt;
    @Column(length = 2048) private String videoUrl;
    @Column(length = 1000) private String errorMessage;

    protected VideoJob() {}

    /** Legacy constructor retained for internal state-machine tests and pre-auth migration compatibility. */
    public VideoJob(String prompt, String language, String sourceType, String imageUrl, int durationSeconds) {
        this(null, prompt, language, sourceType, imageUrl, durationSeconds);
    }

    public VideoJob(UUID ownerId, String prompt, String language, String sourceType, String imageUrl, int durationSeconds) {
        this.id = UUID.randomUUID();
        this.ownerId = ownerId;
        this.prompt = prompt;
        this.language = language;
        this.sourceType = sourceType;
        this.imageUrl = imageUrl;
        this.durationSeconds = durationSeconds;
        this.status = VideoJobStatus.QUEUED;
        this.createdAt = Instant.now();
    }

    public void markProcessing() {
        if (status != VideoJobStatus.QUEUED) throw new IllegalStateException("Only queued jobs can be claimed");
        status = VideoJobStatus.PROCESSING;
        errorMessage = null;
    }
    public void requeueAfterRestart() {
        if (status != VideoJobStatus.PROCESSING) throw new IllegalStateException("Only processing jobs can be recovered after restart");
        status = VideoJobStatus.QUEUED;
        errorMessage = null;
    }
    public void markCompleted(String videoUrl) {
        if (status != VideoJobStatus.PROCESSING) throw new IllegalStateException("Only processing jobs can be completed");
        this.videoUrl = videoUrl;
        this.errorMessage = null;
        this.status = VideoJobStatus.COMPLETED;
    }
    public void markFailed(String message) {
        if (status != VideoJobStatus.PROCESSING && status != VideoJobStatus.QUEUED) throw new IllegalStateException("Only queued or processing jobs can fail");
        this.errorMessage = message == null || message.isBlank() ? "Video rendering failed" : message.substring(0, Math.min(message.length(), 1000));
        this.status = VideoJobStatus.FAILED;
    }
    public UUID getId() { return id; }
    public UUID getOwnerId() { return ownerId; }
    public String getPrompt() { return prompt; }
    public String getLanguage() { return language; }
    public String getSourceType() { return sourceType; }
    public String getImageUrl() { return imageUrl; }
    public int getDurationSeconds() { return durationSeconds; }
    public VideoJobStatus getStatus() { return status; }
    public Instant getCreatedAt() { return createdAt; }
    public String getVideoUrl() { return videoUrl; }
    public String getErrorMessage() { return errorMessage; }
}
