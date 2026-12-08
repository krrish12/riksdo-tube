CREATE TABLE auth_login_attempts (
    email_hash CHAR(64) PRIMARY KEY,
    window_started_at TIMESTAMPTZ NOT NULL,
    failed_attempts INTEGER NOT NULL CHECK (failed_attempts >= 0),
    locked_until TIMESTAMPTZ
);

CREATE INDEX idx_auth_login_attempts_locked_until
    ON auth_login_attempts(locked_until);
