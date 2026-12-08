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

    public AiChatResponse chat(AiChatRequest request) {
        PreparedAiChat prepared = conversations.prepareChat(request);
        AiChatResponse generated = aiPlatform.chat(prepared.messages());
        conversations.appendAssistant(prepared.conversationId(), generated.response());
        return new AiChatResponse(prepared.conversationId(), generated.model(), generated.response());
    }

    public AiChatResponse retry(UUID conversationId) {
        PreparedAiChat prepared = conversations.prepareRetry(conversationId);
        try {
            AiChatResponse generated = aiPlatform.chat(prepared.messages());
            conversations.completeRetry(prepared.conversationId(), generated.response());
            return new AiChatResponse(prepared.conversationId(), generated.model(), generated.response());
        } catch (RuntimeException exception) {
            conversations.releaseRetry(conversationId);
            throw exception;
        }
    }

    public AiConversationResponse getConversation(UUID conversationId) {
        return conversations.getConversation(conversationId);
    }

    public void deleteConversation(UUID conversationId) {
        conversations.deleteConversation(conversationId);
    }
}
