CREATE TABLE compute_workers (
    worker_id VARCHAR(100) PRIMARY KEY,
    display_name VARCHAR(160) NOT NULL,
    status VARCHAR(20) NOT NULL DEFAULT 'OFFLINE',
    capabilities JSONB NOT NULL DEFAULT '[]'::jsonb,
    hardware JSONB NOT NULL DEFAULT '{}'::jsonb,
    last_heartbeat_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX idx_compute_workers_status_heartbeat ON compute_workers(status, last_heartbeat_at DESC);

CREATE TABLE compute_jobs (
    job_id UUID PRIMARY KEY,
    modality VARCHAR(40) NOT NULL,
    status VARCHAR(20) NOT NULL DEFAULT 'QUEUED',
    payload JSONB NOT NULL,
    result JSONB,
    worker_id VARCHAR(100) REFERENCES compute_workers(worker_id),
    error_message TEXT,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    claimed_at TIMESTAMPTZ,
    completed_at TIMESTAMPTZ
);
CREATE INDEX idx_compute_jobs_queue ON compute_jobs(status, modality, created_at);
CREATE INDEX idx_compute_jobs_worker ON compute_jobs(worker_id, status);