package com.riksdo.backend.jobs;

import org.springframework.data.jpa.repository.JpaRepository;
import java.util.List;
import java.util.UUID;

public interface VideoJobRepository extends JpaRepository<VideoJob, UUID> {
    List<VideoJob> findTop50ByOrderByCreatedAtDesc();
}