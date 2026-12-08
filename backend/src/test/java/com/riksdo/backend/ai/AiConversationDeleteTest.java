package com.riksdo.backend.ai;

import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.mockito.Mockito.*;

class AiConversationDeleteTest {
    @Test
    void delegatesConversationDeletionToStoreForAuthenticatedOwner() {
        AiConversationStore conversations = mock(AiConversationStore.class);
        AiPlatformClient aiPlatform = mock(AiPlatformClient.class);
        AiConversationService service = new AiConversationService(conversations, aiPlatform);
        UUID conversationId = UUID.randomUUID();
        UUID ownerId = UUID.randomUUID();

        service.deleteConversation(conversationId, ownerId);

        verify(conversations).deleteConversation(conversationId, ownerId);
        verifyNoInteractions(aiPlatform);
    }
}
