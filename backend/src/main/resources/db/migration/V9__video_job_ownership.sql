ALTER TABLE video_jobs ADD COLUMN IF NOT EXISTS owner_id UUID REFERENCES app_users(id) ON DELETE CASCADE;
CREATE INDEX IF NOT EXISTS idx_video_jobs_owner_created ON video_jobs(owner_id, created_at DESC);
