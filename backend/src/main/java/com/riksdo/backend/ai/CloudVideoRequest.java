package com.riksdo.backend.ai;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public record CloudVideoRequest(
    @NotBlank @Size(min = 3, max = 5000) String prompt,
    @Min(2) @Max(15) int duration,
    @Pattern(regexp = "720p|1080p") String resolution,
    @Pattern(regexp = "16:9|9:16|1:1|4:3|3:4") String aspect_ratio,
    boolean cost_acknowledged
) {
    public CloudVideoRequest {
        if (duration == 0) duration = 5;
        if (resolution == null || resolution.isBlank()) resolution = "720p";
        if (aspect_ratio == null || aspect_ratio.isBlank()) aspect_ratio = "16:9";
    }
}
