package com.riksdo.backend.jobs;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.UUID;

@Service
public class VideoJobService {
    private final VideoJobRepository repository;
    private final VideoJobRenderWorker worker;
    private final boolean externalRenderer;

    public VideoJobService(VideoJobRepository repository, VideoJobRenderWorker worker,
            @Value("${riksdo.renderer.mode:local}") String rendererMode) {
        this.repository = repository;
        this.worker = worker;
        if (!"local".equalsIgnoreCase(rendererMode) && !"external".equalsIgnoreCase(rendererMode)) {
            throw new IllegalArgumentException("riksdo.renderer.mode must be local or external");
        }
        this.externalRenderer = "external".equalsIgnoreCase(rendererMode);
    }

    @Transactional
    public VideoJobResponse create(CreateVideoJobRequest request) {
        String sourceType = request.sourceType().trim().toUpperCase();
        if (!sourceType.equals("TEXT") && !sourceType.equals("IMAGE")) {
            throw new IllegalArgumentException("sourceType must be TEXT or IMAGE");
        }
        int durationSeconds = request.durationSeconds() == null ? 15 : request.durationSeconds();
        if (durationSeconds < 5 || durationSeconds > 60 || durationSeconds % 5 != 0) {
            throw new IllegalArgumentException("durationSeconds must be 5 to 60 in 5-second increments");
        }
        int durationSeconds = request.durationSeconds() == null ? 15 : request.durationSeconds();
        if (durationSeconds < 5 || durationSeconds > 60 || durationSeconds % 5 != 0) {
            throw new IllegalArgumentException("durationSeconds must be 5 to 60 in 5-second increments");
        }
        if (sourceType.equals("IMAGE") && (request.imageUrl() == null || request.imageUrl().isBlank())) {
            throw new IllegalArgumentException("imageUrl is required for IMAGE jobs");
        }
        if (sourceType.equals("TEXT") && request.imageUrl() != null && !request.imageUrl().isBlank()) {
            throw new IllegalArgumentException("imageUrl is not allowed for TEXT jobs");
        }
        VideoJob saved = repository.save(new VideoJob(
            request.prompt().trim(), request.language().trim(), sourceType,
            request.imageUrl() == null ? null : request.imageUrl().trim(), durationSeconds
        ));
        UUID id = saved.getId();
        if (!externalRenderer) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override public void afterCommit() { worker.render(id); }
            });
        }
        return VideoJobResponse.from(saved);
    }

    @Transactional(readOnly = true)
    public VideoJobResponse get(UUID id) {
        return repository.findById(id).map(VideoJobResponse::from)
                .orElseThrow(() -> new VideoJobNotFoundException(id));
    }

    @Transactional
    public RendererJobPayload claimNext() {
        return repository.findFirstByStatusAndSourceTypeOrderByCreatedAtAsc(VideoJobStatus.QUEUED, "TEXT").map(job -> {
            job.markProcessing();
            return RendererJobPayload.from(job);
        }).orElse(null);
    }

    @Transactional
    public void complete(UUID id, String outputUrl) {
        VideoJob job = repository.findById(id).orElseThrow(() -> new VideoJobNotFoundException(id));
        job.markCompleted(outputUrl);
    }

    @Transactional
    public void fail(UUID id, String message) {
        VideoJob job = repository.findById(id).orElseThrow(() -> new VideoJobNotFoundException(id));
        job.markFailed(message);
    }
}
