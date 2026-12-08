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
    public PreparedAiChat prepareChat(AiChatRequest request, UUID ownerId) {
        UUID conversationId = request.conversationId();
        if (conversationId == null) {
            conversationId = UUID.randomUUID();
            jdbc.update("INSERT INTO ai_conversations (id, owner_id) VALUES (?, ?)", conversationId, ownerId);
        } else {
            jdbc.update("""
                INSERT INTO ai_conversations (id, owner_id) VALUES (?, ?)
                ON CONFLICT (id) DO NOTHING
                """, conversationId, ownerId);
            requireOwned(conversationId, ownerId);
            jdbc.update("UPDATE ai_conversations SET updated_at = NOW() WHERE id = ? AND owner_id = ?",
                conversationId, ownerId);
        }
        jdbc.update(
            "INSERT INTO ai_messages (conversation_id, role, content) VALUES (?, 'user', ?)",
            conversationId, request.message());
        return preparedContext(conversationId);
    }

    @Transactional
    public PreparedAiChat prepareRetry(UUID conversationId, UUID ownerId) {
        requireOwned(conversationId, ownerId);
        List<String> latestRoles = jdbc.query(
            "SELECT role FROM ai_messages WHERE conversation_id = ? ORDER BY created_at DESC, id DESC LIMIT 1",
            (rs, rowNum) -> rs.getString("role"), conversationId);
        String latestRole = latestRoles.isEmpty() ? null : latestRoles.get(0);
        if (!"user".equals(latestRole)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "There is no unanswered user message to retry");
        }

        int claimed = jdbc.update("""
            INSERT INTO ai_retry_claims (conversation_id, claimed_at)
            VALUES (?, NOW())
            ON CONFLICT (conversation_id) DO UPDATE
                SET claimed_at = NOW()
                WHERE ai_retry_claims.claimed_at < NOW() - INTERVAL '30 minutes'
            """, conversationId);
        if (claimed == 0) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "A retry is already in progress");
        }
        return preparedContext(conversationId);
    }

    private void requireOwned(UUID conversationId, UUID ownerId) {
        Boolean exists = jdbc.queryForObject(
            "SELECT EXISTS (SELECT 1 FROM ai_conversations WHERE id = ? AND owner_id = ?)",
            Boolean.class, conversationId, ownerId);
        if (!Boolean.TRUE.equals(exists)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Conversation not found");
        }
    }

    private PreparedAiChat preparedContext(UUID conversationId) {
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
    public void appendAssistant(UUID conversationId, UUID ownerId, String response) {
        int inserted = jdbc.update("""
            INSERT INTO ai_messages (conversation_id, role, content)
            SELECT id, 'assistant', ? FROM ai_conversations WHERE id = ? AND owner_id = ?
            """, response, conversationId, ownerId);
        if (inserted == 0) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Conversation not found");
    }

    @Transactional
    public void completeRetry(UUID conversationId, UUID ownerId, String response) {
        appendAssistant(conversationId, ownerId, response);
        jdbc.update("DELETE FROM ai_retry_claims WHERE conversation_id = ?", conversationId);
    }

    @Transactional
    public void releaseRetry(UUID conversationId) {
        jdbc.update("DELETE FROM ai_retry_claims WHERE conversation_id = ?", conversationId);
    }

    @Transactional(readOnly = true)
    public AiConversationResponse getConversation(UUID conversationId, UUID ownerId) {
        requireOwned(conversationId, ownerId);
        List<AiMessage> messages = jdbc.query(
            "SELECT role, content FROM ai_messages WHERE conversation_id = ? ORDER BY created_at, id",
            (rs, rowNum) -> new AiMessage(rs.getString("role"), rs.getString("content")), conversationId);
        return new AiConversationResponse(conversationId, messages);
    }

    @Transactional
    public void deleteConversation(UUID conversationId, UUID ownerId) {
        jdbc.update("DELETE FROM ai_conversations WHERE id = ? AND owner_id = ?", conversationId, ownerId);
    }
}
