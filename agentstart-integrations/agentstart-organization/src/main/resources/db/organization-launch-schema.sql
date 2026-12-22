-- Reserve the server run id before execution. A crash never permits a blind retry.
CREATE TABLE IF NOT EXISTS org_flow_launch (
    tenant_id VARCHAR(64) NOT NULL,
    conversation_id VARCHAR(128) NOT NULL,
    message_id VARCHAR(128) NOT NULL,
    app_id VARCHAR(128) NOT NULL,
    workflow_id VARCHAR(128) NOT NULL,
    requester_user_id VARCHAR(128) NOT NULL,
    run_id VARCHAR(64) NOT NULL,
    created_at BIGINT NOT NULL,
    PRIMARY KEY (tenant_id, conversation_id, message_id, app_id),
    UNIQUE (tenant_id, run_id)
);
