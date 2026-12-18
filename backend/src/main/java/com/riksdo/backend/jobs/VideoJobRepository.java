package com.riksdo.backend.jobs;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import jakarta.persistence.LockModeType;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface VideoJobRepository extends JpaRepository<VideoJob, UUID> {
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<VideoJob> findFirstByStatusAndSourceTypeOrderByCreatedAtAsc(VideoJobStatus status, String sourceType);
    Optional<VideoJob> findByIdAndOwnerId(UUID id, UUID ownerId);
    List<VideoJob> findAllByStatus(VideoJobStatus status);
    List<VideoJob> findAllByStatusAndSourceTypeOrderByCreatedAtAsc(VideoJobStatus status, String sourceType);
}
