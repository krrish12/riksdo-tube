package com.riksdo.backend.jobs;

import jakarta.validation.constraints.NotBlank;\nimport jakarta.validation.constraints.Max;\nimport jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;

public record CreateVideoJobRequest(
    @NotBlank @Size(max = 4000) String prompt,
    @NotBlank @Size(max = 40) String language,
    @NotBlank @Size(max = 20) String sourceType,
    @Size(max = 2048) String imageUrl
) {}