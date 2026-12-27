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

-- Idempotent upgrade for existing installations. Old rows were stored in MinIO.
ALTER TABLE generated_artifact ADD COLUMN IF NOT EXISTS storage_provider VARCHAR(64) NOT NULL DEFAULT 'minio';
ALTER TABLE generated_artifact ADD COLUMN IF NOT EXISTS object_url TEXT;

-- Application code is snapshotted at registration; object_key is allocated before uploading.
ALTER TABLE generated_artifact ADD COLUMN IF NOT EXISTS app_code VARCHAR(100);

-- Separate retry identity from the database snowflake primary key. Existing hashes remain readable.
ALTER TABLE generated_artifact ADD COLUMN IF NOT EXISTS dedup_key VARCHAR(64);
UPDATE generated_artifact SET dedup_key=id WHERE dedup_key IS NULL;
CREATE UNIQUE INDEX IF NOT EXISTS uk_artifact_dedup ON generated_artifact(dedup_key);
ALTER TABLE artifact_generation ADD COLUMN IF NOT EXISTS dedup_key VARCHAR(64);
UPDATE artifact_generation SET dedup_key=id WHERE dedup_key IS NULL;
CREATE UNIQUE INDEX IF NOT EXISTS uk_artifact_generation_dedup ON artifact_generation(dedup_key);

-- Personal library entries are references. Removing an entry never deletes the underlying image.
CREATE TABLE IF NOT EXISTS digital_human_material (
 tenant_id VARCHAR(128) NOT NULL, owner_id VARCHAR(128) NOT NULL,
 artifact_id VARCHAR(64) NOT NULL REFERENCES generated_artifact(id) ON DELETE CASCADE,
 name VARCHAR(80) NOT NULL, created_at BIGINT NOT NULL, updated_at BIGINT NOT NULL,
 PRIMARY KEY (tenant_id, owner_id, artifact_id)
);
CREATE INDEX IF NOT EXISTS idx_digital_human_material_owner
 ON digital_human_material(tenant_id, owner_id, updated_at, artifact_id);

-- A message slot pins an immutable version, never a mutable "latest" pointer.
-- A save reserves its slot and version in the same transaction as artifact publication.
CREATE TABLE IF NOT EXISTS chat_artifact_ref (
 ref_id VARCHAR(36) PRIMARY KEY, document_id VARCHAR(36) NOT NULL,
 version_no INTEGER NOT NULL, base_ref_id VARCHAR(36),
 tenant_id VARCHAR(128) NOT NULL, owner_id VARCHAR(128) NOT NULL,
 app_id VARCHAR(256) NOT NULL, conversation_id VARCHAR(256) NOT NULL,
 turn_id VARCHAR(256) NOT NULL, slot_no INTEGER NOT NULL,
 artifact_id VARCHAR(64) REFERENCES generated_artifact(id),
 renderer VARCHAR(128) NOT NULL, title VARCHAR(512) NOT NULL,
 request_hash VARCHAR(64) NOT NULL, recall_enabled BOOLEAN NOT NULL DEFAULT FALSE,
 created_at BIGINT NOT NULL,
 UNIQUE (tenant_id, owner_id, app_id, conversation_id, turn_id, slot_no),
 UNIQUE (document_id, version_no)
);
CREATE INDEX IF NOT EXISTS idx_chat_artifact_recent
 ON chat_artifact_ref(tenant_id, owner_id, app_id, conversation_id, recall_enabled, created_at);

-- Keep one compact, committed reply per turn for workflow history fallback. A resumed run may have multiple turns.
ALTER TABLE chat_artifact_ref ADD COLUMN IF NOT EXISTS reply_run_id VARCHAR(256);
ALTER TABLE chat_artifact_ref ADD COLUMN IF NOT EXISTS reply_body TEXT;
ALTER TABLE chat_artifact_ref ADD COLUMN IF NOT EXISTS reply_order BIGINT;
CREATE INDEX IF NOT EXISTS idx_chat_artifact_reply
 ON chat_artifact_ref(tenant_id, app_id, conversation_id, owner_id, reply_run_id);
