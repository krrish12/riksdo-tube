package com.riksdo.backend.jobs;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.List;
import java.util.UUID;

/**
 * Recovers jobs whose FFmpeg process was interrupted by an application restart.
 * The database update commits before workers are dispatched.
 */
@Service
public class VideoJobRecoveryService {
    private static final Logger log = LoggerFactory.getLogger(VideoJobRecoveryService.class);

    private final VideoJobRepository repository;
    private final VideoJobRenderWorker worker;
    private final boolean localRenderer;

    public VideoJobRecoveryService(
            VideoJobRepository repository,
            VideoJobRenderWorker worker,
            @Value("${riksdo.renderer.mode:local}") String rendererMode) {
        this.repository = repository;
        this.worker = worker;
        this.localRenderer = "local".equalsIgnoreCase(rendererMode);
    }

    @EventListener(ApplicationReadyEvent.class)
    @Transactional
    public void recoverInterruptedJobs() {
        List<VideoJob> interrupted = repository.findAllByStatus(VideoJobStatus.PROCESSING);
        for (VideoJob job : interrupted) {
            job.requeueAfterRestart();
            log.warn("Recovered interrupted video job; jobId={}, sourceType={}",
                    job.getId(), job.getSourceType());
        }

        if (!localRenderer) {
            log.info("External renderer mode: recovered jobs remain queued for the renderer poller");
            return;
        }

        List<UUID> queuedIds = repository
                .findAllByStatusAndSourceTypeOrderByCreatedAtAsc(VideoJobStatus.QUEUED, "TEXT")
                .stream()
                .map(VideoJob::getId)
                .toList();

        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                log.info("Dispatching {} queued TEXT video jobs after startup recovery", queuedIds.size());
                queuedIds.forEach(worker::render);
            }
        });
    }
}
