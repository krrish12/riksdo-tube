package com.riksdo.backend.ai;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;

import java.util.UUID;

@Service
@ConditionalOnProperty(prefix = "riksdo.ai", name = "enabled", havingValue = "true")
public class AiConversationService {
    private final AiConversationStore conversations;
    private final AiPlatformClient aiPlatform;

    public AiConversationService(AiConversationStore conversations, AiPlatformClient aiPlatform) {
        this.conversations = conversations;
        this.aiPlatform = aiPlatform;
    }

    public AiChatResponse chat(AiChatRequest request, UUID ownerId) {
        PreparedAiChat prepared = conversations.prepareChat(request, ownerId);
        AiChatResponse generated = aiPlatform.chat(prepared.messages());
        conversations.appendAssistant(prepared.conversationId(), ownerId, generated.response());
        return new AiChatResponse(prepared.conversationId(), generated.model(), generated.response());
    }

    public AiChatResponse retry(UUID conversationId, UUID ownerId) {
        PreparedAiChat prepared = conversations.prepareRetry(conversationId, ownerId);
        try {
            AiChatResponse generated = aiPlatform.chat(prepared.messages());
            conversations.completeRetry(prepared.conversationId(), ownerId, generated.response());
            return new AiChatResponse(prepared.conversationId(), generated.model(), generated.response());
        } catch (RuntimeException exception) {
            conversations.releaseRetry(conversationId);
            throw exception;
        }
    }

    public AiConversationResponse getConversation(UUID conversationId, UUID ownerId) {
        return conversations.getConversation(conversationId, ownerId);
    }

    public void deleteConversation(UUID conversationId, UUID ownerId) {
        conversations.deleteConversation(conversationId, ownerId);
    }
}
