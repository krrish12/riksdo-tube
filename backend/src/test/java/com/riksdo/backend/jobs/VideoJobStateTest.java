package com.riksdo.backend.jobs;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class VideoJobStateTest {

    @Test
    void textJobMovesFromQueuedThroughProcessingToCompleted() {
        VideoJob job = new VideoJob("A test story", "English", "TEXT", null, 15);

        assertEquals(VideoJobStatus.QUEUED, job.getStatus());
        assertEquals(15, job.getDurationSeconds());
        assertEquals(15, job.getDurationSeconds());
        job.markProcessing();
        assertEquals(VideoJobStatus.PROCESSING, job.getStatus());

        job.markCompleted("/api/v1/video-jobs/" + job.getId() + "/video");

        assertEquals(VideoJobStatus.COMPLETED, job.getStatus());
        assertEquals("/api/v1/video-jobs/" + job.getId() + "/video", job.getVideoUrl());
        assertNull(job.getErrorMessage());
    }

    @Test
    void unsupportedImageJobCanBeMarkedFailedWhileQueued() {
        VideoJob job = new VideoJob("Animate this image", "English", "IMAGE", "https://example.com/image.png", 15);

        job.markFailed("Secure image upload is not configured");

        assertEquals(VideoJobStatus.FAILED, job.getStatus());
        assertEquals("Secure image upload is not configured", job.getErrorMessage());
    }

    @Test
    void completedJobCannotBeClaimedAgain() {
        VideoJob job = new VideoJob("A test story", "English", "TEXT", null, 15);
        job.markProcessing();
        job.markCompleted("/video.mp4");

        assertThrows(IllegalStateException.class, job::markProcessing);
    }

    @Test
    void queuedJobCannotBeCompletedWithoutProcessing() {
        VideoJob job = new VideoJob("A test story", "English", "TEXT", null, 15);

        assertThrows(IllegalStateException.class, () -> job.markCompleted("/video.mp4"));
    }
}
