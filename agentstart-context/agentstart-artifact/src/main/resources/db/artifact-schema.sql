CREATE TABLE IF NOT EXISTS generated_artifact (
 id VARCHAR(64) PRIMARY KEY, tenant_id VARCHAR(128) NOT NULL, owner_id VARCHAR(128) NOT NULL,
 conversation_id VARCHAR(256) NOT NULL, execution_id VARCHAR(256) NOT NULL,
 run_id VARCHAR(256), node_id VARCHAR(128), source VARCHAR(128) NOT NULL,
 title VARCHAR(512) NOT NULL, filename VARCHAR(512) NOT NULL, kind VARCHAR(32) NOT NULL,
 mime_type VARCHAR(128) NOT NULL, source_url TEXT NOT NULL, bucket VARCHAR(128), object_key VARCHAR(512),
 byte_size BIGINT NOT NULL DEFAULT 0, status VARCHAR(32) NOT NULL, attempts INTEGER NOT NULL DEFAULT 0,
 next_attempt BIGINT NOT NULL, created_at BIGINT NOT NULL, updated_at BIGINT NOT NULL,
 error_code VARCHAR(128)
);
CREATE INDEX IF NOT EXISTS idx_artifact_owner ON generated_artifact(tenant_id, owner_id, created_at);
CREATE INDEX IF NOT EXISTS idx_artifact_queue ON generated_artifact(status, next_attempt);

-- A generation receipt prevents a completed provider call from being repeated during storage recovery.
CREATE TABLE IF NOT EXISTS artifact_generation (
 id VARCHAR(64) PRIMARY KEY, tenant_id VARCHAR(128) NOT NULL, owner_id VARCHAR(128) NOT NULL,
 execution_id VARCHAR(256) NOT NULL, source VARCHAR(256) NOT NULL, request_hash VARCHAR(64) NOT NULL,
 output_json TEXT NOT NULL, created_at BIGINT NOT NULL
);
