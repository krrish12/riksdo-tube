package com.riksdo.backend.ai;

import java.util.UUID;

public record AiChatResponse(UUID conversationId, String model, String response) {}
