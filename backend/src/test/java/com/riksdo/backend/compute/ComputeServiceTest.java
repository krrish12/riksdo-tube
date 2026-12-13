package com.riksdo.backend.compute;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.server.ResponseStatusException;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class ComputeServiceTest {
    private JdbcTemplate jdbc;
    private ComputeService service;
    private ComputeArtifactStorage artifactStorage;

    @BeforeEach
    void setUp() {
        jdbc = mock(JdbcTemplate.class);
        artifactStorage = mock(ComputeArtifactStorage.class);
        service = new ComputeService(jdbc, new ObjectMapper(), "worker-secret", artifactStorage);
        when(jdbc.queryForObject(anyString(), eq(Integer.class), any(Object[].class))).thenReturn(1);
    }

    @Test
    void videoJobCompletionRequiresStoredArtifactRecordAndFile() {
        UUID jobId = UUID.randomUUID();
        when(jdbc.queryForObject(contains("artifact_path"), eq(Integer.class),
                eq(jobId), eq("worker-1"))).thenReturn(0);

        ResponseStatusException error = assertThrows(ResponseStatusException.class,
                () -> service.complete("worker-1", jobId, new ObjectMapper().createObjectNode()));

        assertEquals(409, error.getStatusCode().value());
        verify(jdbc, never()).update(startsWith("UPDATE compute_jobs SET status='SUCCEEDED'"),
                any(), any(), any());
    }

    @Test
    void videoJobCompletionRejectsMissingStoredFile() {
        UUID jobId = UUID.randomUUID();
        ResponseStatusException error = assertThrows(ResponseStatusException.class,
                () -> service.complete("worker-1", jobId, new ObjectMapper().createObjectNode()));

        assertEquals(409, error.getStatusCode().value());
        verify(artifactStorage).resolve(jobId);
        verify(jdbc, never()).update(startsWith("UPDATE compute_jobs SET status='SUCCEEDED'"),
                any(), any(), any());
    }

    @Test
    void videoJobCompletesWhenArtifactRecordAndFileExist() {
        UUID jobId = UUID.randomUUID();
        when(artifactStorage.resolve(jobId)).thenReturn(java.nio.file.Path.of("/tmp/video.mp4"));
        when(jdbc.update(contains("UPDATE compute_jobs SET status='SUCCEEDED'"), any(), eq(jobId), eq("worker-1")))
                .thenReturn(1);

        var response = service.complete("worker-1", jobId, new ObjectMapper().createObjectNode());

        assertEquals("SUCCEEDED", response.get("status"));
        verify(artifactStorage).resolve(jobId);
        verify(jdbc).update(contains("?::jsonb || COALESCE(result"), any(), eq(jobId), eq("worker-1"));
    }

    @Test
    void rejectsNonObjectCompletionResult() {
        UUID jobId = UUID.randomUUID();
        var invalidResult = new ObjectMapper().createArrayNode().add("not-an-object");

        ResponseStatusException error = assertThrows(ResponseStatusException.class,
                () -> service.complete("worker-1", jobId, invalidResult));

        assertEquals(400, error.getStatusCode().value());
        verify(jdbc, never()).update(startsWith("UPDATE compute_jobs SET status='SUCCEEDED'"),
                any(), any(), any());
    }

    @Test
    void videoArtifactUploadIsRestrictedToRunningVideoJobs() {
        UUID jobId = UUID.randomUUID();
        when(jdbc.queryForObject(contains("AND modality='text_to_video'"), eq(Integer.class),
                eq(jobId), eq("worker-1"))).thenReturn(0);

        ResponseStatusException error = assertThrows(ResponseStatusException.class,
                () -> service.storeArtifact("worker-1", jobId,
                        new java.io.ByteArrayInputStream(new byte[256]), 256));

        assertEquals(409, error.getStatusCode().value());
        verifyNoInteractions(artifactStorage);
    }
}
