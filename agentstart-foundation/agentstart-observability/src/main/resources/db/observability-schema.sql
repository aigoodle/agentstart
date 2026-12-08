-- agent-start-observability schema (portable across H2 and MySQL/Postgres).
-- goodle_llm_calls was agent_llm_call; renamed for cross-project consistency.

CREATE TABLE IF NOT EXISTS goodle_llm_calls (
    id                VARCHAR(64) NOT NULL,
    tenant_id         VARCHAR(64) NOT NULL DEFAULT 'default',
    app_id            VARCHAR(64),
    provider          VARCHAR(128),
    model             VARCHAR(255),
    prompt_tokens     INT,
    completion_tokens INT,
    total_tokens      INT,
    cost_micros       BIGINT,
    latency_ms        BIGINT,
    success           BOOLEAN,
    error_type        VARCHAR(255),
    created_at        TIMESTAMP,
    updated_at        TIMESTAMP,
    PRIMARY KEY (id)
);

CREATE INDEX IF NOT EXISTS idx_llm_call_model ON goodle_llm_calls (model);
CREATE INDEX IF NOT EXISTS idx_llm_call_created ON goodle_llm_calls (created_at);

-- Existing installations retain unscoped historical records.
ALTER TABLE goodle_llm_calls ADD COLUMN IF NOT EXISTS app_id VARCHAR(64);
CREATE INDEX IF NOT EXISTS idx_llm_call_app_created ON goodle_llm_calls (tenant_id, app_id, created_at);

ALTER TABLE goodle_llm_calls ADD COLUMN IF NOT EXISTS conversation_id VARCHAR(255);
ALTER TABLE goodle_llm_calls ADD COLUMN IF NOT EXISTS run_id VARCHAR(64);
ALTER TABLE goodle_llm_calls ADD COLUMN IF NOT EXISTS node_id VARCHAR(255);
ALTER TABLE goodle_llm_calls ADD COLUMN IF NOT EXISTS input_json TEXT;
ALTER TABLE goodle_llm_calls ADD COLUMN IF NOT EXISTS output_json TEXT;
CREATE INDEX IF NOT EXISTS idx_llm_call_run ON goodle_llm_calls (tenant_id, app_id, run_id);

ALTER TABLE goodle_llm_calls ALTER COLUMN conversation_id TYPE VARCHAR(255);
