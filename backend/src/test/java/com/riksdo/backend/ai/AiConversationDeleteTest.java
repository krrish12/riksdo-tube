package com.riksdo.backend.ai;

import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.mockito.Mockito.*;

class AiConversationDeleteTest {
    @Test
    void delegatesConversationDeletionToStore() {
        AiConversationStore conversations = mock(AiConversationStore.class);
        AiPlatformClient aiPlatform = mock(AiPlatformClient.class);
        AiConversationService service = new AiConversationService(conversations, aiPlatform);
        UUID conversationId = UUID.randomUUID();

        service.deleteConversation(conversationId);

        verify(conversations).deleteConversation(conversationId);
        verifyNoInteractions(aiPlatform);
    }
}
