package com.riksdo.backend.ai;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

@Service
@ConditionalOnProperty(prefix = "riksdo.ai", name = "enabled", havingValue = "true")
public class AiConversationService {
    private static final int MAX_CONTEXT_MESSAGES = 20;

    private final JdbcTemplate jdbc;
    private final AiPlatformClient aiPlatform;

    public AiConversationService(JdbcTemplate jdbc, AiPlatformClient aiPlatform) {
        this.jdbc = jdbc;
        this.aiPlatform = aiPlatform;
    }

    @Transactional
    public AiChatResponse chat(AiChatRequest request) {
        UUID conversationId = request.conversationId();
        if (conversationId == null) {
            conversationId = UUID.randomUUID();
            jdbc.update("INSERT INTO ai_conversations (id) VALUES (?)", conversationId);
        } else {
            int updated = jdbc.update(
                "UPDATE ai_conversations SET updated_at = NOW() WHERE id = ?", conversationId);
            if (updated == 0) {
                throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Conversation not found");
            }
        }

        jdbc.update(
            "INSERT INTO ai_messages (conversation_id, role, content) VALUES (?, 'user', ?)",
            conversationId, request.message());

        List<AiMessage> context = new ArrayList<>(jdbc.query("""
            SELECT role, content FROM (
                SELECT id, role, content, created_at
                FROM ai_messages
                WHERE conversation_id = ?
                ORDER BY created_at DESC, id DESC
                LIMIT ?
            ) recent
            ORDER BY created_at ASC, id ASC
            """,
            (rs, rowNum) -> new AiMessage(rs.getString("role"), rs.getString("content")),
            conversationId, MAX_CONTEXT_MESSAGES));

        AiChatResponse generated = aiPlatform.chat(context);
        jdbc.update(
            "INSERT INTO ai_messages (conversation_id, role, content) VALUES (?, 'assistant', ?)",
            conversationId, generated.response());
        return new AiChatResponse(conversationId, generated.model(), generated.response());
    }

    @Transactional(readOnly = true)
    public AiConversationResponse getConversation(UUID conversationId) {
        Boolean exists = jdbc.queryForObject(
            "SELECT EXISTS (SELECT 1 FROM ai_conversations WHERE id = ?)",
            Boolean.class, conversationId);
        if (!Boolean.TRUE.equals(exists)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Conversation not found");
        }
        List<AiMessage> messages = jdbc.query(
            "SELECT role, content FROM ai_messages WHERE conversation_id = ? ORDER BY created_at, id",
            (rs, rowNum) -> new AiMessage(rs.getString("role"), rs.getString("content")),
            conversationId);
        return new AiConversationResponse(conversationId, messages);
    }

    @Transactional
    public void deleteConversation(UUID conversationId) {
        // The V2 foreign key removes all messages atomically with their conversation.
        jdbc.update("DELETE FROM ai_conversations WHERE id = ?", conversationId);
    }
}
