package com.riksdo.backend.jobs;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.util.UUID;
@Service
public class VideoJobService {
    private final VideoJobRepository repository;
    public VideoJobService(VideoJobRepository repository) { this.repository = repository; }
    @Transactional
    public VideoJobResponse create(CreateVideoJobRequest request) {
        String sourceType = request.sourceType().trim().toUpperCase();
        if (!sourceType.equals("TEXT") && !sourceType.equals("IMAGE")) throw new IllegalArgumentException("sourceType must be TEXT or IMAGE");
        if (sourceType.equals("IMAGE") && (request.imageUrl() == null || request.imageUrl().isBlank())) throw new IllegalArgumentException("imageUrl is required for IMAGE jobs");
        if (sourceType.equals("TEXT") && request.imageUrl() != null && !request.imageUrl().isBlank()) throw new IllegalArgumentException("imageUrl is not allowed for TEXT jobs");
        return VideoJobResponse.from(repository.save(new VideoJob(request.prompt().trim(), request.language().trim(),
            sourceType, request.imageUrl() == null ? null : request.imageUrl().trim())));
    }
    @Transactional(readOnly = true)
    public VideoJobResponse get(UUID id) {
        return repository.findById(id).map(VideoJobResponse::from).orElseThrow(() -> new VideoJobNotFoundException(id));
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