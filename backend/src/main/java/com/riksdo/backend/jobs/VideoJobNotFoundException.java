package com.riksdo.backend.jobs;

import java.util.UUID;

public class VideoJobNotFoundException extends RuntimeException {
    public VideoJobNotFoundException(UUID id) { super("Video job not found: " + id); }
}