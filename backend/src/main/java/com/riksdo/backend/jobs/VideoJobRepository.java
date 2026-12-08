package com.riksdo.backend.jobs;

import org.springframework.data.jpa.repository.JpaRepository;
import java.util.UUID;

public interface VideoJobRepository extends JpaRepository<VideoJob, UUID> {}