package com.riksdo.backend.ai;

import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.UUID;

import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

class AiConversationDeleteTest {
    @Test
    void deletesConversationAndReliesOnForeignKeyCascadeForMessages() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        AiPlatformClient aiPlatform = mock(AiPlatformClient.class);
        AiConversationService service = new AiConversationService(jdbc, aiPlatform);
        UUID conversationId = UUID.randomUUID();

        service.deleteConversation(conversationId);

        verify(jdbc).update(
            eq("DELETE FROM ai_conversations WHERE id = ?"),
            eq(conversationId)
        );
        verifyNoInteractions(aiPlatform);
    }
}
