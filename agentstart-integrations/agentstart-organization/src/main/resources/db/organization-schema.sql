-- All time columns are UTC epoch milliseconds. Resource ids are opaque strings.
CREATE TABLE IF NOT EXISTS org_request (
 tenant_id VARCHAR(128) NOT NULL, user_id VARCHAR(128) NOT NULL, request_key VARCHAR(128) NOT NULL,
 digest VARCHAR(64) NOT NULL, resource_id VARCHAR(128) NOT NULL, created_at BIGINT NOT NULL,
 PRIMARY KEY (tenant_id, user_id, request_key)
);
CREATE TABLE IF NOT EXISTS im_conversation (
 tenant_id VARCHAR(128) NOT NULL, id VARCHAR(128) NOT NULL, name VARCHAR(200) NOT NULL,
 kind VARCHAR(16) NOT NULL, owner_id VARCHAR(128) NOT NULL, agent_user_id VARCHAR(128),
 direct_key VARCHAR(64), last_seq BIGINT NOT NULL DEFAULT 0, updated_at BIGINT NOT NULL,
 PRIMARY KEY(tenant_id,id), UNIQUE(tenant_id,direct_key)
);
CREATE TABLE IF NOT EXISTS im_member (
 tenant_id VARCHAR(128) NOT NULL, conversation_id VARCHAR(128) NOT NULL, user_id VARCHAR(128) NOT NULL,
 visible_from BIGINT NOT NULL, read_seq BIGINT NOT NULL, PRIMARY KEY(tenant_id,conversation_id,user_id)
);
CREATE INDEX IF NOT EXISTS ix_im_membership ON im_member(tenant_id,user_id,conversation_id);
CREATE TABLE IF NOT EXISTS im_message (
 tenant_id VARCHAR(128) NOT NULL, conversation_id VARCHAR(128) NOT NULL, id VARCHAR(128) NOT NULL,
 seq BIGINT NOT NULL, sender_id VARCHAR(128) NOT NULL, sender_name VARCHAR(256) NOT NULL, sender_type VARCHAR(16) NOT NULL,
 body TEXT NOT NULL, reply_to_id VARCHAR(128), mentions TEXT, work_item_id VARCHAR(128), created_at BIGINT NOT NULL,
 PRIMARY KEY(tenant_id,id), UNIQUE(tenant_id,conversation_id,seq)
);
CREATE TABLE IF NOT EXISTS org_user_cursor (
 tenant_id VARCHAR(128) NOT NULL, user_id VARCHAR(128) NOT NULL, last_seq BIGINT NOT NULL,
 PRIMARY KEY(tenant_id,user_id)
);
CREATE TABLE IF NOT EXISTS org_user_event (
 tenant_id VARCHAR(128) NOT NULL, user_id VARCHAR(128) NOT NULL, seq BIGINT NOT NULL,
 kind VARCHAR(24) NOT NULL, resource_id VARCHAR(128) NOT NULL, created_at BIGINT NOT NULL,
 PRIMARY KEY(tenant_id,user_id,seq)
);
CREATE TABLE IF NOT EXISTS org_work_item (
 tenant_id VARCHAR(128) NOT NULL, id VARCHAR(128) NOT NULL, requester_user_id VARCHAR(128) NOT NULL,
 assignee_user_id VARCHAR(128), supervisor_id VARCHAR(128), status VARCHAR(32) NOT NULL, title VARCHAR(200) NOT NULL,
 description TEXT NOT NULL, task_type VARCHAR(128) NOT NULL, assignment_json TEXT NOT NULL,
 execution_mode VARCHAR(24) NOT NULL, result_schema TEXT, result_json TEXT, agent_run_id VARCHAR(128),
 conversation_id VARCHAR(128), message_id VARCHAR(128), parent_id VARCHAR(128),
 run_id VARCHAR(128), node_id VARCHAR(128), wait_id VARCHAR(128), version BIGINT NOT NULL, assignment_revision BIGINT NOT NULL,
 created_at BIGINT NOT NULL, updated_at BIGINT NOT NULL, due_at BIGINT, remind_at BIGINT, escalate_at BIGINT, accepted_at BIGINT,
 PRIMARY KEY(tenant_id,id), UNIQUE(tenant_id,run_id,node_id,wait_id)
);
CREATE INDEX IF NOT EXISTS ix_org_assignee ON org_work_item(tenant_id,assignee_user_id,status,updated_at);
CREATE INDEX IF NOT EXISTS ix_org_requester ON org_work_item(tenant_id,requester_user_id,updated_at);
CREATE INDEX IF NOT EXISTS ix_org_due ON org_work_item(status,due_at);
CREATE TABLE IF NOT EXISTS org_work_event (
 tenant_id VARCHAR(128) NOT NULL, work_item_id VARCHAR(128) NOT NULL, version BIGINT NOT NULL,
 action VARCHAR(40) NOT NULL, actor_id VARCHAR(128) NOT NULL, actor_name VARCHAR(256) NOT NULL,
 description TEXT NOT NULL, assignment_revision BIGINT NOT NULL, assignee_user_id VARCHAR(128), created_at BIGINT NOT NULL,
 PRIMARY KEY (tenant_id,work_item_id,version)
);
CREATE TABLE IF NOT EXISTS org_work_notice (
 tenant_id VARCHAR(128) NOT NULL, work_item_id VARCHAR(128) NOT NULL, kind VARCHAR(24) NOT NULL,
 description TEXT NOT NULL, created_at BIGINT NOT NULL,
 PRIMARY KEY(tenant_id,work_item_id,kind)
);
CREATE TABLE IF NOT EXISTS org_work_draft (
 tenant_id VARCHAR(128) NOT NULL, work_item_id VARCHAR(128) NOT NULL, user_id VARCHAR(128) NOT NULL,
 assignment_revision BIGINT NOT NULL, draft TEXT NOT NULL, updated_at BIGINT NOT NULL,
 PRIMARY KEY (tenant_id,work_item_id,user_id,assignment_revision)
);
CREATE TABLE IF NOT EXISTS org_job (
 tenant_id VARCHAR(128) NOT NULL, id VARCHAR(128) NOT NULL, kind VARCHAR(24) NOT NULL,
 user_id VARCHAR(128) NOT NULL, resource_id VARCHAR(128) NOT NULL, payload TEXT NOT NULL,
 expected_version BIGINT NOT NULL, available_at BIGINT NOT NULL, lease_id VARCHAR(128), lease_until BIGINT,
 PRIMARY KEY(tenant_id,id)
);
CREATE INDEX IF NOT EXISTS ix_org_available ON org_job(available_at,lease_until);
CREATE TABLE IF NOT EXISTS org_worker (
 tenant_id VARCHAR(128) NOT NULL, user_id VARCHAR(128) NOT NULL, lease_id VARCHAR(128), lease_until BIGINT,
 PRIMARY KEY(tenant_id,user_id)
);
CREATE TABLE IF NOT EXISTS org_work_attempt (
 tenant_id VARCHAR(128) NOT NULL, id VARCHAR(128) NOT NULL, work_item_id VARCHAR(128) NOT NULL,
 assignee_user_id VARCHAR(128) NOT NULL, expected_version BIGINT NOT NULL, agent_run_id VARCHAR(128),
 app_id VARCHAR(128), agent_version_id VARCHAR(128), policy_version BIGINT,
 status VARCHAR(32) NOT NULL, started_at BIGINT NOT NULL, finished_at BIGINT,
 PRIMARY KEY(tenant_id,id)
);
