ALTER TABLE compute_jobs ADD COLUMN user_id UUID;
CREATE INDEX idx_compute_jobs_user_created ON compute_jobs(user_id, created_at DESC);
