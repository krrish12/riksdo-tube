package com.riksdo.backend.jobs;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import jakarta.persistence.LockModeType;
import java.util.Optional;
import java.util.UUID;

public interface VideoJobRepository extends JpaRepository<VideoJob, UUID> {
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select job from VideoJob job where job.status = com.riksdo.backend.jobs.VideoJobStatus.QUEUED order by job.createdAt asc")
    Optional<VideoJob> findNextQueuedForUpdate();
}