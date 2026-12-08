package com.riksdo.backend.ai;

import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Size;

import java.util.Map;

public record AiMediaTaskRequest(
    @Size(max = 8000) String prompt,
    @Size(max = 40) String language,
    @Size(max = 2048) String input_url,
    Map<String, Object> options
) {
    @AssertTrue(message = "At least one of prompt or input_url is required")
    public boolean hasPromptOrInput() {
        return (prompt != null && !prompt.isBlank()) || (input_url != null && !input_url.isBlank());
    }
}
