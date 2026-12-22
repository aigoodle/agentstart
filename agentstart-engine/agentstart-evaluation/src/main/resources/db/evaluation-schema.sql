-- AgentStart evaluation. Only frozen versions can be run. Timestamps are epoch milliseconds.
CREATE TABLE IF NOT EXISTS goodle_eval_sets (
    id VARCHAR(64) PRIMARY KEY, tenant_id VARCHAR(128) NOT NULL, created_by VARCHAR(128) NOT NULL,
    name VARCHAR(160) NOT NULL, description TEXT NOT NULL, revision INTEGER NOT NULL,
    case_count INTEGER NOT NULL, draft_json TEXT NOT NULL, created_at BIGINT NOT NULL, updated_at BIGINT NOT NULL
);
CREATE TABLE IF NOT EXISTS goodle_eval_set_versions (
    id VARCHAR(64) PRIMARY KEY, tenant_id VARCHAR(128) NOT NULL, created_by VARCHAR(128) NOT NULL,
    set_id VARCHAR(64) NOT NULL, version_no INTEGER NOT NULL, case_count INTEGER NOT NULL,
    content_hash VARCHAR(64) NOT NULL, created_at BIGINT NOT NULL,
    UNIQUE(tenant_id, set_id, version_no)
);
CREATE TABLE IF NOT EXISTS goodle_eval_cases (
    tenant_id VARCHAR(128) NOT NULL, version_id VARCHAR(64) NOT NULL, case_key VARCHAR(160) NOT NULL,
    position_no INTEGER NOT NULL, case_json TEXT NOT NULL,
    PRIMARY KEY(tenant_id, version_id, case_key)
);
CREATE TABLE IF NOT EXISTS goodle_eval_runs (
    id VARCHAR(64) PRIMARY KEY, tenant_id VARCHAR(128) NOT NULL, created_by VARCHAR(128) NOT NULL,
    request_id VARCHAR(128) NOT NULL, version_id VARCHAR(64) NOT NULL, parent_id VARCHAR(64),
    operation VARCHAR(24) NOT NULL, plan_json TEXT NOT NULL, offline_json TEXT, plan_hash VARCHAR(64) NOT NULL,
    target_hash VARCHAR(64) NOT NULL, status VARCHAR(24) NOT NULL, error_text TEXT,
    planned_count INTEGER NOT NULL, completed_count INTEGER NOT NULL, summary_json TEXT,
    baseline_by VARCHAR(128), baseline_at BIGINT, created_at BIGINT NOT NULL, updated_at BIGINT NOT NULL,
    lease_until BIGINT NOT NULL, UNIQUE(tenant_id,created_by,request_id)
);
CREATE TABLE IF NOT EXISTS goodle_eval_run_items (
    id VARCHAR(64) PRIMARY KEY, tenant_id VARCHAR(128) NOT NULL, run_id VARCHAR(64) NOT NULL,
    case_key VARCHAR(160) NOT NULL, repeat_no INTEGER NOT NULL, status VARCHAR(24) NOT NULL,
    error_text TEXT, observation_json TEXT, source_item_id VARCHAR(64),
    started_at BIGINT, finished_at BIGINT, UNIQUE(tenant_id, run_id, case_key, repeat_no)
);
CREATE TABLE IF NOT EXISTS goodle_eval_scores (
    tenant_id VARCHAR(128) NOT NULL, item_id VARCHAR(64) NOT NULL, score_json TEXT NOT NULL,
    created_at BIGINT NOT NULL, PRIMARY KEY(tenant_id, item_id)
);
CREATE TABLE IF NOT EXISTS goodle_eval_reviews (
    id VARCHAR(64) PRIMARY KEY, tenant_id VARCHAR(128) NOT NULL, item_id VARCHAR(64) NOT NULL,
    revision INTEGER NOT NULL, decision VARCHAR(16) NOT NULL, reason TEXT NOT NULL,
    created_by VARCHAR(128) NOT NULL, created_at BIGINT NOT NULL, UNIQUE(tenant_id, item_id, revision)
);
CREATE INDEX IF NOT EXISTS goodle_eval_owner_sets ON goodle_eval_sets(tenant_id,created_by,updated_at);
CREATE INDEX IF NOT EXISTS goodle_eval_owner_runs ON goodle_eval_runs(tenant_id,created_by,created_at);
CREATE INDEX IF NOT EXISTS goodle_eval_run_status ON goodle_eval_runs(tenant_id,status,lease_until);
