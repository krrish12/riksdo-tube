package com.riksdo.backend.jobs;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
public record RendererFailureRequest(@NotBlank @Size(max = 1000) String message) {}