-- PostgreSQL / H2 PostgreSQL mode. Deadlines use UTC epoch milliseconds.
CREATE TABLE IF NOT EXISTS codex_job (
    job_id VARCHAR(64) PRIMARY KEY,
    tenant_id VARCHAR(128) NOT NULL,
    owner_id VARCHAR(128) NOT NULL,
    client_id VARCHAR(128) NOT NULL,
    client_request_id VARCHAR(128) NOT NULL,
    target_id VARCHAR(128) NOT NULL,
    request_json TEXT NOT NULL,
    origin_json TEXT,
    status VARCHAR(32) NOT NULL,
    created_at BIGINT NOT NULL,
    deadline_at BIGINT NOT NULL,
    result_json TEXT,
    error_json TEXT,
    UNIQUE (tenant_id, client_id, client_request_id)
);
CREATE INDEX IF NOT EXISTS ix_codex_queue ON codex_job (tenant_id, target_id, status, created_at, job_id);
CREATE INDEX IF NOT EXISTS ix_codex_deadline ON codex_job (status, deadline_at);

-- Only active leases occupy slot 1. Closed attempts retain the receipt and token hash,
-- never the original lease credential. A lost worker must not re-execute a job.
CREATE TABLE IF NOT EXISTS codex_attempt (
    attempt_id VARCHAR(64) PRIMARY KEY,
    job_id VARCHAR(64) NOT NULL UNIQUE REFERENCES codex_job(job_id),
    tenant_id VARCHAR(128) NOT NULL,
    target_id VARCHAR(128) NOT NULL,
    claim_request_id VARCHAR(128) NOT NULL,
    active_slot INTEGER CHECK (active_slot = 1),
    lease_until BIGINT NOT NULL,
    lease_token VARCHAR(64),
    token_hash VARCHAR(64) NOT NULL,
    progress_message VARCHAR(512),
    receipt_hash VARCHAR(64),
    UNIQUE (tenant_id, target_id, claim_request_id),
    UNIQUE (tenant_id, target_id, active_slot)
);
CREATE INDEX IF NOT EXISTS ix_codex_lease ON codex_attempt (active_slot, lease_until);

-- The slot is reserved before I/O. Avoid an FK lock on the live attempt during
-- that I/O: another transaction must be able to cancel or expire its unique slot.
-- The service validates the immutable attempt before reserving and again at commit.
CREATE TABLE IF NOT EXISTS codex_job_artifact (
    attempt_id VARCHAR(64) NOT NULL,
    slot VARCHAR(180) NOT NULL,
    sha256 VARCHAR(64) NOT NULL,
    artifact_id VARCHAR(128) UNIQUE,
    PRIMARY KEY (attempt_id, slot)
);
