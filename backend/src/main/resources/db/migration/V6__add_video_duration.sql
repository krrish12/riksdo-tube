ALTER TABLE video_jobs ADD COLUMN IF NOT EXISTS duration_seconds INTEGER NOT NULL DEFAULT 15;
ALTER TABLE video_jobs ADD CONSTRAINT chk_video_jobs_duration_seconds CHECK (duration_seconds BETWEEN 5 AND 60 AND duration_seconds % 5 = 0);
