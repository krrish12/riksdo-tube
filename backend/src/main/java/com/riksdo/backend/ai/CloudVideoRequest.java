package com.riksdo.backend.ai;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public record CloudVideoRequest(
    @NotBlank @Size(min = 3, max = 2000) String prompt,
    @Pattern(regexp = "agnes-video-2\\.5(-flash)?") String model,
    @Min(4) @Max(12) int seconds,
    @Pattern(regexp = "16:9|9:16|1:1|4:3|3:4|21:9") String aspect_ratio,
    @Size(max = 2048) String image_url
) {
    public CloudVideoRequest {
        if (model == null || model.isBlank()) model = "agnes-video-2.5-flash";
        if (seconds == 0) seconds = 5;
        if (aspect_ratio == null || aspect_ratio.isBlank()) aspect_ratio = "16:9";
    }
}
