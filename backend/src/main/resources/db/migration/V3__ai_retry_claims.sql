CREATE TABLE ai_retry_claims (
    conversation_id UUID PRIMARY KEY
        REFERENCES ai_conversations(id) ON DELETE CASCADE,
    claimed_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE INDEX idx_ai_retry_claims_claimed_at
    ON ai_retry_claims (claimed_at);
