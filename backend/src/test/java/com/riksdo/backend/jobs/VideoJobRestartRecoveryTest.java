package com.riksdo.backend.jobs;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class VideoJobRestartRecoveryTest {
    @Test
    void processingJobCanBeRequeuedAfterRestart() {
        VideoJob job = new VideoJob("A short sunrise video", "en", "TEXT", null, 15);
        job.markProcessing();

        job.requeueAfterRestart();

        assertEquals(VideoJobStatus.QUEUED, job.getStatus());
    }

    @Test
    void completedJobCannotBeRequeuedAfterRestart() {
        VideoJob job = new VideoJob("A short sunrise video", "en", "TEXT", null, 15);
        job.markProcessing();
        job.markCompleted("/api/v1/video-jobs/test/video");

        assertThrows(IllegalStateException.class, job::requeueAfterRestart);
        assertEquals(VideoJobStatus.COMPLETED, job.getStatus());
    }
}
