package com.riksdo.backend.jobs;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.UUID;

@Service
public class VideoJobService {
    private final VideoJobRepository repository;
    private final VideoJobRenderWorker worker;

    public VideoJobService(VideoJobRepository repository, VideoJobRenderWorker worker) {
        this.repository = repository;
        this.worker = worker;
    }

    @Transactional
    public VideoJobResponse create(CreateVideoJobRequest request) {
        String sourceType = request.sourceType().trim().toUpperCase();
        if (!sourceType.equals("TEXT") && !sourceType.equals("IMAGE")) {
            throw new IllegalArgumentException("sourceType must be TEXT or IMAGE");
        }
        if (sourceType.equals("IMAGE") && (request.imageUrl() == null || request.imageUrl().isBlank())) {
            throw new IllegalArgumentException("imageUrl is required for IMAGE jobs");
        }
        if (sourceType.equals("TEXT") && request.imageUrl() != null && !request.imageUrl().isBlank()) {
            throw new IllegalArgumentException("imageUrl is not allowed for TEXT jobs");
        }
        VideoJob saved = repository.save(new VideoJob(
            request.prompt().trim(), request.language().trim(), sourceType,
            request.imageUrl() == null ? null : request.imageUrl().trim()
        ));
        UUID id = saved.getId();
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override public void afterCommit() { worker.render(id); }
        });
        return VideoJobResponse.from(saved);
    }

    @Transactional(readOnly = true)
    public VideoJobResponse get(UUID id) {
        return repository.findById(id).map(VideoJobResponse::from)
            .orElseThrow(() -> new VideoJobNotFoundException(id));
    }
}
