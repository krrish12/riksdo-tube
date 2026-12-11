package com.riksdo.backend.compute;

import com.fasterxml.jackson.databind.JsonNode;
import com.riksdo.backend.auth.AuthenticatedUser;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.http.ContentDisposition;
import org.springframework.http.ResponseEntity;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.nio.file.Path;
import java.nio.file.Files;

@RestController
@RequestMapping("/api/v1/compute")
public class ComputeController {
    private final ComputeService service;

    public ComputeController(ComputeService service) { this.service = service; }

    @GetMapping("/status")
    public Map<String, Object> status(HttpServletRequest request) {
        AuthenticatedUser.require(request);
        return service.status();
    }

    @PostMapping("/jobs")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public Map<String, Object> submit(@Valid @RequestBody SubmitJob body, HttpServletRequest request) {
        UUID userId = AuthenticatedUser.require(request);
        return service.submit(userId, body.modality(), body.payload());
    }

    @GetMapping("/jobs/{jobId}")
    public Map<String, Object> job(@PathVariable UUID jobId, HttpServletRequest request) {
        UUID userId = AuthenticatedUser.require(request);
        return service.job(jobId, userId);
    }


    @GetMapping("/jobs/{jobId}/video")
    public ResponseEntity<Resource> downloadVideo(@PathVariable UUID jobId, HttpServletRequest request) throws java.io.IOException {
        UUID userId = AuthenticatedUser.require(request);
        Path path = service.downloadArtifact(jobId, userId);
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType("video/mp4"))
                .contentLength(Files.size(path))
                .header(HttpHeaders.CONTENT_DISPOSITION,
                        ContentDisposition.attachment().filename("riksdo-" + jobId + ".mp4").build().toString())
                .body(new FileSystemResource(path));
    }

    @PostMapping("/workers/register")
    public Map<String, Object> register(@Valid @RequestBody RegisterWorker body,
                                        @RequestHeader(value = "Authorization", required = false) String authorization) {
        service.authorizeWorker(authorization);
        return service.register(body.workerId(), body.displayName(), body.capabilities(), body.hardware());
    }

    @PostMapping("/workers/{workerId}/heartbeat")
    public Map<String, Object> heartbeat(@PathVariable String workerId,
                                         @RequestBody(required = false) Heartbeat body,
                                         @RequestHeader(value = "Authorization", required = false) String authorization) {
        service.authorizeWorker(authorization);
        return service.heartbeat(workerId, body == null ? null : body.hardware());
    }

    @PostMapping("/workers/{workerId}/jobs/claim")
    public Map<String, Object> claim(@PathVariable String workerId,
                                    @RequestBody(required = false) ClaimRequest body,
                                    @RequestHeader(value = "Authorization", required = false) String authorization) {
        service.authorizeWorker(authorization);
        return service.claim(workerId, body == null ? List.of() : body.capabilities());
    }

    @PostMapping(value = "/workers/{workerId}/jobs/{jobId}/artifact", consumes = "multipart/form-data")
    public Map<String, Object> uploadArtifact(@PathVariable String workerId, @PathVariable UUID jobId,
                                              @RequestPart("file") MultipartFile file,
                                              @RequestHeader(value = "Authorization", required = false) String authorization) throws java.io.IOException {
        service.authorizeWorker(authorization);
        if (file.getSize() > 500L * 1024 * 1024) throw new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE, "Video exceeds 500 MB");
        if (file.isEmpty()) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Video file is empty");
        try (var input = file.getInputStream()) {\n            return service.storeArtifact(workerId, jobId, input, file.getSize());\n        }
    }

    @PostMapping("/workers/{workerId}/jobs/{jobId}/complete")
    public Map<String, Object> complete(@PathVariable String workerId, @PathVariable UUID jobId,
                                        @RequestBody CompleteJob body,
                                        @RequestHeader(value = "Authorization", required = false) String authorization) {
        service.authorizeWorker(authorization);
        return service.complete(workerId, jobId, body.result());
    }

    @PostMapping("/workers/{workerId}/jobs/{jobId}/fail")
    public Map<String, Object> fail(@PathVariable String workerId, @PathVariable UUID jobId,
                                   @RequestBody FailJob body,
                                   @RequestHeader(value = "Authorization", required = false) String authorization) {
        service.authorizeWorker(authorization);
        return service.fail(workerId, jobId, body.error());
    }

    public record SubmitJob(@NotBlank @Size(max=40) String modality, JsonNode payload) {}
    public record RegisterWorker(@NotBlank @Size(max=100) String workerId,
                                 @NotBlank @Size(max=160) String displayName,
                                 List<String> capabilities, JsonNode hardware) {}
    public record Heartbeat(JsonNode hardware) {}
    public record ClaimRequest(List<String> capabilities) {}
    public record CompleteJob(JsonNode result) {}
    public record FailJob(@NotBlank @Size(max=2000) String error) {}
}