CREATE TABLE IF NOT EXISTS telemetry_runs (
    tenant_id VARCHAR(128) NOT NULL,
    id VARCHAR(36) NOT NULL,
    trace_id VARCHAR(36) NOT NULL,
    parent_run_id VARCHAR(36),
    app_id VARCHAR(128),
    conversation_id VARCHAR(256),
    dotted_order VARCHAR(8192) NOT NULL,
    run_type VARCHAR(32) NOT NULL,
    status VARCHAR(32) NOT NULL,
    start_time VARCHAR(40) NOT NULL,
    end_time VARCHAR(40),
    revision BIGINT NOT NULL,
    payload TEXT NOT NULL,
    PRIMARY KEY (tenant_id, id)
);
CREATE INDEX IF NOT EXISTS telemetry_runs_trace ON telemetry_runs(tenant_id, trace_id);
CREATE INDEX IF NOT EXISTS telemetry_runs_app ON telemetry_runs(tenant_id, app_id, start_time);
