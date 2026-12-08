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
        // Persist and read context in a short transaction, then release the DB connection
        // before potentially slow model inference.
        PreparedAiChat prepared = conversations.prepareChat(request);
        AiChatResponse generated = aiPlatform.chat(prepared.messages());

        // Persist the assistant response in a separate short transaction.
        conversations.appendAssistant(prepared.conversationId(), generated.response());
        return new AiChatResponse(
            prepared.conversationId(), generated.model(), generated.response());
    }

    public AiConversationResponse getConversation(UUID conversationId) {
        return conversations.getConversation(conversationId);
    }

    @Transactional
    public void deleteConversation(UUID conversationId) {
        // The V2 foreign key removes all messages atomically with their conversation.
        jdbc.update("DELETE FROM ai_conversations WHERE id = ?", conversationId);
    }
}
