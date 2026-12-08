package com.riksdo.backend.ai;

import java.util.List;
import java.util.UUID;

public record AiConversationResponse(UUID conversationId, List<AiMessage> messages) {}
