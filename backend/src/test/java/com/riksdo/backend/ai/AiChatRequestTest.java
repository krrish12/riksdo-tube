package com.riksdo.backend.ai;

import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class AiChatRequestTest {
    @Test
    void conversationIdIsOptionalForStartingANewConversation() {
        AiChatRequest request = new AiChatRequest("Hello", null);
        assertNull(request.conversationId());
        assertEquals("Hello", request.message());
    }

    @Test
    void conversationIdCanContinueAnExistingConversation() {
        UUID id = UUID.randomUUID();
        AiChatRequest request = new AiChatRequest("Continue", id);
        assertEquals(id, request.conversationId());
    }
}
