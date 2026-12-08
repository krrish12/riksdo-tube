package com.riksdo.backend.ai;

import jakarta.validation.Valid;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

import java.util.UUID;

@RestController
@RequestMapping("/api/v1/ai")
@ConditionalOnProperty(prefix = "riksdo.ai", name = "enabled", havingValue = "true")
public class AiChatController {
    private final AiConversationService conversations;

    public AiChatController(AiConversationService conversations) {
        this.conversations = conversations;
    }

    @PostMapping("/chat")
    @ResponseStatus(HttpStatus.OK)
    public AiChatResponse chat(@Valid @RequestBody AiChatRequest request) {
        return conversations.chat(request);
    }

    @PostMapping("/chat/{conversationId}/retry")
    public AiChatResponse retry(@PathVariable UUID conversationId) {
        return conversations.retry(conversationId);
    }

    @GetMapping("/chat/{conversationId}")
    public AiConversationResponse getConversation(@PathVariable UUID conversationId) {
        return conversations.getConversation(conversationId);
    }

    @DeleteMapping("/chat/{conversationId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteConversation(@PathVariable UUID conversationId) {
        conversations.deleteConversation(conversationId);
    }
}
