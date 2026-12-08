package com.riksdo.backend.jobs;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
public record RendererCompletionRequest(
    @NotBlank @Size(max = 2048) @Pattern(regexp = "https://.+") String outputUrl
) {}