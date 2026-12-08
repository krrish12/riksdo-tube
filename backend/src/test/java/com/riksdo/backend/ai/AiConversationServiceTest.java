package com.riksdo.backend.ai;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.*;

class AiConversationServiceTest {
    @Test
    void runsModelInferenceBetweenShortPersistenceOperations() {
        AiConversationStore store = mock(AiConversationStore.class);
        AiPlatformClient model = mock(AiPlatformClient.class);
        AiConversationService service = new AiConversationService(store, model);
        UUID id = UUID.randomUUID();
        AiChatRequest request = new AiChatRequest("Hello", id);
        List<AiMessage> context = List.of(new AiMessage("user", "Hello"));

        when(store.prepareChat(request)).thenReturn(new PreparedAiChat(id, context));
        when(model.chat(context)).thenReturn(new AiChatResponse(null, "Qwen", "Hi there"));

        AiChatResponse response = service.chat(request);

        assertEquals(id, response.conversationId());
        assertEquals("Hi there", response.response());
        var order = inOrder(store, model);
        order.verify(store).prepareChat(request);
        order.verify(model).chat(context);
        order.verify(store).appendAssistant(id, "Hi there");
    }

    @Test
    void completesRetryAndReleasesItsClaimAtomically() {
        AiConversationStore store = mock(AiConversationStore.class);
        AiPlatformClient model = mock(AiPlatformClient.class);
        AiConversationService service = new AiConversationService(store, model);
        UUID id = UUID.randomUUID();
        List<AiMessage> context = List.of(new AiMessage("user", "Try again"));
        when(store.prepareRetry(id)).thenReturn(new PreparedAiChat(id, context));
        when(model.chat(context)).thenReturn(new AiChatResponse(null, "Qwen", "Recovered"));

        AiChatResponse response = service.retry(id);

        assertEquals(id, response.conversationId());
        assertEquals("Recovered", response.response());
        var order = inOrder(store, model);
        order.verify(store).prepareRetry(id);
        order.verify(model).chat(context);
        order.verify(store).completeRetry(id, "Recovered");
        verify(store, never()).appendAssistant(any(), anyString());
        verify(store, never()).releaseRetry(id);
    }

    @Test
    void releasesRetryClaimWhenModelInferenceFails() {
        AiConversationStore store = mock(AiConversationStore.class);
        AiPlatformClient model = mock(AiPlatformClient.class);
        AiConversationService service = new AiConversationService(store, model);
        UUID id = UUID.randomUUID();
        List<AiMessage> context = List.of(new AiMessage("user", "Try again"));
        when(store.prepareRetry(id)).thenReturn(new PreparedAiChat(id, context));
        when(model.chat(context)).thenThrow(new IllegalStateException("model offline"));

        try {
            service.retry(id);
        } catch (IllegalStateException expected) {
            // The retry claim is released so the user can try again.
        }

        verify(store).prepareRetry(id);
        verify(store).releaseRetry(id);
        verify(store, never()).completeRetry(any(), anyString());
    }

    @Test
    void doesNotPersistAssistantMessageWhenInferenceFails() {
        AiConversationStore store = mock(AiConversationStore.class);
        AiPlatformClient model = mock(AiPlatformClient.class);
        AiConversationService service = new AiConversationService(store, model);
        UUID id = UUID.randomUUID();
        AiChatRequest request = new AiChatRequest("Hello", id);
        List<AiMessage> context = List.of(new AiMessage("user", "Hello"));

        when(store.prepareChat(request)).thenReturn(new PreparedAiChat(id, context));
        when(model.chat(context)).thenThrow(new IllegalStateException("model offline"));

        try {
            service.chat(request);
        } catch (IllegalStateException expected) {
            // The request fails, but no database transaction is held during model inference.
        }

        verify(store).prepareChat(request);
        verify(store, never()).appendAssistant(any(), anyString());
    }
}
