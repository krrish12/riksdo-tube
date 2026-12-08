package com.riksdo.backend.jobs;

import jakarta.validation.Valid;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/renderer")
public class RendererController {
    private final VideoJobService service;
    private final String token;

    public RendererController(VideoJobService service, @Value("${riksdo.renderer.token:}") String token) {
        this.service = service;
        this.token = token;
    }

    @GetMapping("/jobs/next")
    public ResponseEntity<RendererJobPayload> claimNext(@RequestHeader(value = "Authorization", required = false) String authorization) {
        authorize(authorization);
        RendererJobPayload job = service.claimNext();
        return job == null ? ResponseEntity.noContent().build() : ResponseEntity.ok(job);
    }

    @PutMapping("/jobs/{jobId}/complete")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void complete(@RequestHeader(value = "Authorization", required = false) String authorization,
        @PathVariable UUID jobId, @Valid @RequestBody RendererCompletionRequest request) {
        authorize(authorization);
        service.complete(jobId, request.outputUrl());
    }

    @PutMapping("/jobs/{jobId}/fail")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void fail(@RequestHeader(value = "Authorization", required = false) String authorization,
        @PathVariable UUID jobId, @Valid @RequestBody RendererFailureRequest request) {
        authorize(authorization);
        service.fail(jobId, request.message());
    }

    private void authorize(String authorization) {
        if (token == null || token.isBlank()) throw new RendererNotConfiguredException();
        String expected = "Bearer " + token;
        boolean valid = authorization != null && MessageDigest.isEqual(
            expected.getBytes(StandardCharsets.UTF_8), authorization.getBytes(StandardCharsets.UTF_8));
        if (!valid) throw new RendererUnauthorizedException();
    }
}