CREATE TABLE IF NOT EXISTS org_agent_policy (
    tenant_id VARCHAR(128) NOT NULL,
    user_id VARCHAR(128) NOT NULL,
    version BIGINT NOT NULL,
    policy_json TEXT NOT NULL,
    chat_enabled BOOLEAN NOT NULL DEFAULT FALSE,
    updated_at BIGINT NOT NULL,
    PRIMARY KEY (tenant_id, user_id)
);

ALTER TABLE org_agent_policy ADD COLUMN IF NOT EXISTS chat_enabled BOOLEAN NOT NULL DEFAULT FALSE;
CREATE INDEX IF NOT EXISTS idx_org_agent_chat ON org_agent_policy (tenant_id,chat_enabled);

CREATE TABLE IF NOT EXISTS org_agent_policy_event (
    tenant_id VARCHAR(128) NOT NULL,
    user_id VARCHAR(128) NOT NULL,
    version BIGINT NOT NULL,
    policy_json TEXT NOT NULL,
    created_at BIGINT NOT NULL,
    PRIMARY KEY (tenant_id, user_id, version)
);

-- Only accepted work items can generate evidence. No message, transcript, or tool argument is stored here.
CREATE TABLE IF NOT EXISTS org_skill_evidence (
    tenant_id VARCHAR(128) NOT NULL,
    user_id VARCHAR(128) NOT NULL,
    task_id VARCHAR(128) NOT NULL,
    source VARCHAR(32) NOT NULL,
    skill VARCHAR(128) NOT NULL,
    contribution VARCHAR(32) NOT NULL,
    run_id VARCHAR(128),
    created_at BIGINT NOT NULL,
    PRIMARY KEY (tenant_id, user_id, task_id, source, skill)
);
CREATE INDEX IF NOT EXISTS idx_org_evidence_recent ON org_skill_evidence(tenant_id, user_id, created_at);
