package com.riksdo.backend.ai;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.UUID;

@Service
@ConditionalOnProperty(prefix = "riksdo.ai", name = "enabled", havingValue = "true")
public class AiConversationStore {
    private static final int MAX_CONTEXT_MESSAGES = 20;
    private final JdbcTemplate jdbc;

    public AiConversationStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Transactional
    public PreparedAiChat prepareChat(AiChatRequest request) {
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

        List<AiMessage> context = jdbc.query("""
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
            conversationId, MAX_CONTEXT_MESSAGES);

        return new PreparedAiChat(conversationId, context);
    }

    @Transactional
    public PreparedAiChat prepareRetry(UUID conversationId) {
        Boolean exists = jdbc.queryForObject(
            "SELECT EXISTS (SELECT 1 FROM ai_conversations WHERE id = ?)",
            Boolean.class, conversationId);
        if (!Boolean.TRUE.equals(exists)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Conversation not found");
        }

        String lastRole = jdbc.query(
            "SELECT role FROM ai_messages WHERE conversation_id = ? ORDER BY id DESC LIMIT 1",
            rs -> rs.next() ? rs.getString("role") : null,
            conversationId);
        if (!"user".equals(lastRole)) {
            throw new ResponseStatusException(
                HttpStatus.CONFLICT, "There is no unanswered user message to retry");
        }

        List<AiMessage> context = jdbc.query("""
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
            conversationId, MAX_CONTEXT_MESSAGES);

        return new PreparedAiChat(conversationId, context);
    }

    @Transactional
    public void appendAssistant(UUID conversationId, String response) {
        jdbc.update(
            "INSERT INTO ai_messages (conversation_id, role, content) VALUES (?, 'assistant', ?)",
            conversationId, response);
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
}
