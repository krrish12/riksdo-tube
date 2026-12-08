package com.riksdo.backend.ai;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.util.UUID;

public record AiChatRequest(
    @NotBlank @Size(max = 8000) String message,
    UUID conversationId
) {}
