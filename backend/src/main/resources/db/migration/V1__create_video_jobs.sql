CREATE TABLE IF NOT EXISTS video_jobs (
    id UUID PRIMARY KEY,
    prompt VARCHAR(4000) NOT NULL,
    language VARCHAR(40) NOT NULL,
    source_type VARCHAR(20) NOT NULL,
    image_url VARCHAR(2048),
    status VARCHAR(20) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL,
    video_url VARCHAR(2048),
    error_message VARCHAR(1000)
);
CREATE INDEX IF NOT EXISTS idx_video_jobs_created_at ON video_jobs (created_at DESC);
ALTER TABLE video_jobs ADD COLUMN IF NOT EXISTS video_url VARCHAR(2048);
ALTER TABLE video_jobs ADD COLUMN IF NOT EXISTS error_message VARCHAR(1000);
