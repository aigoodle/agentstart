-- AgentStart, MySQL 8.4. Use on an empty database. Existing tables are left unchanged.
-- Inline indexes include the final state of each module's additive migrations.
-- Binary NO PAD comparisons preserve case and trailing spaces in opaque identifiers.
-- LONGTEXT preserves serialized JSON verbatim and supports large workflow and document payloads.

-- model-schema.sql

CREATE TABLE IF NOT EXISTS goodle_model_provider (
    id VARCHAR(64) NOT NULL,
    tenant_id VARCHAR(64) NOT NULL DEFAULT 'system',
    name VARCHAR(255) NOT NULL,
    label VARCHAR(255) NOT NULL,
    description VARCHAR(1024),
    icon VARCHAR(255),
    svg_icon LONGTEXT,
    supported_model_types LONGTEXT NOT NULL,
    credential_schema LONGTEXT NOT NULL,
    default_parameter_rules LONGTEXT,
    implementation_key VARCHAR(128) NOT NULL,
    default_base_url VARCHAR(1024),
    source VARCHAR(32) NOT NULL DEFAULT 'builtin',
    sort_order INT NOT NULL DEFAULT 0,
    enabled BOOLEAN NOT NULL DEFAULT TRUE,
    supports_remote_model_listing BOOLEAN NOT NULL DEFAULT FALSE,
    created_at DATETIME(6),
    updated_at DATETIME(6),
    PRIMARY KEY (id),
    KEY idx_model_provider_tenant_name (tenant_id, name)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

CREATE TABLE IF NOT EXISTS goodle_predefined_model (
    id VARCHAR(64) NOT NULL,
    tenant_id VARCHAR(64) NOT NULL DEFAULT 'system',
    provider_name VARCHAR(255) NOT NULL,
    model VARCHAR(255) NOT NULL,
    label VARCHAR(255) NOT NULL,
    model_type VARCHAR(32) NOT NULL,
    features LONGTEXT,
    context_length INT,
    dimensions INT,
    parameter_rules LONGTEXT,
    sort_order INT NOT NULL DEFAULT 0,
    created_at DATETIME(6),
    updated_at DATETIME(6),
    PRIMARY KEY (id),
    KEY idx_predef_provider_type (provider_name, model_type),
    KEY idx_predef_tenant_provider (tenant_id, provider_name)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

CREATE TABLE IF NOT EXISTS goodle_provider_credential (
    id VARCHAR(64) NOT NULL,
    tenant_id VARCHAR(64) NOT NULL DEFAULT 'default',
    provider_name VARCHAR(128) NOT NULL,
    credential_name VARCHAR(128),
    encrypted_config LONGTEXT,
    enabled BOOLEAN NOT NULL DEFAULT TRUE,
    created_at DATETIME(6),
    updated_at DATETIME(6),
    PRIMARY KEY (id),
    KEY idx_agent_cred_tenant_provider (tenant_id, provider_name)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

CREATE TABLE IF NOT EXISTS goodle_model (
    id VARCHAR(64) NOT NULL,
    tenant_id VARCHAR(64) NOT NULL DEFAULT 'default',
    provider_name VARCHAR(128) NOT NULL,
    model_name VARCHAR(255) NOT NULL,
    model_type VARCHAR(32) NOT NULL,
    credential_id VARCHAR(64),
    encrypted_config LONGTEXT,
    enabled BOOLEAN NOT NULL DEFAULT TRUE,
    is_default BOOLEAN NOT NULL DEFAULT FALSE,
    created_at DATETIME(6),
    updated_at DATETIME(6),
    PRIMARY KEY (id),
    KEY idx_agent_model_tenant_type (tenant_id, model_type)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

CREATE TABLE IF NOT EXISTS goodle_provider_model_setting (
    id VARCHAR(64) NOT NULL,
    tenant_id VARCHAR(64) NOT NULL DEFAULT 'default',
    provider_name VARCHAR(128) NOT NULL,
    model_name VARCHAR(255) NOT NULL,
    model_type VARCHAR(32) NOT NULL,
    enabled BOOLEAN NOT NULL DEFAULT TRUE,
    load_balancing_enabled BOOLEAN NOT NULL DEFAULT FALSE,
    created_at DATETIME(6),
    updated_at DATETIME(6),
    PRIMARY KEY (id),
    KEY idx_setting_lookup (tenant_id, provider_name, model_name, model_type)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

CREATE TABLE IF NOT EXISTS goodle_tenant_default_model (
    id VARCHAR(64) NOT NULL,
    tenant_id VARCHAR(64) NOT NULL DEFAULT 'default',
    provider_name VARCHAR(128) NOT NULL,
    model_name VARCHAR(255) NOT NULL,
    model_type VARCHAR(32) NOT NULL,
    created_at DATETIME(6),
    updated_at DATETIME(6),
    PRIMARY KEY (id),
    KEY idx_default_tenant_type (tenant_id, model_type)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

CREATE TABLE IF NOT EXISTS goodle_prompt_template (
    id VARCHAR(64) NOT NULL,
    tenant_id VARCHAR(64) NOT NULL DEFAULT 'default',
    name VARCHAR(255) NOT NULL,
    category VARCHAR(64),
    description VARCHAR(1024),
    content LONGTEXT NOT NULL,
    tags_json LONGTEXT,
    created_at DATETIME(6),
    updated_at DATETIME(6),
    PRIMARY KEY (id),
    KEY idx_prompt_tenant_category (tenant_id, category)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

-- knowledge-schema.sql

CREATE TABLE IF NOT EXISTS goodle_dataset (
    id VARCHAR(64) NOT NULL,
    tenant_id VARCHAR(64) NOT NULL DEFAULT 'default',
    name VARCHAR(255) NOT NULL,
    description LONGTEXT,
    embedding_model_id VARCHAR(64),
    indexing_technique VARCHAR(32),
    process_rule_json LONGTEXT,
    retrieval_config_json LONGTEXT,
    vector_store VARCHAR(64),
    active_index_version_id VARCHAR(64),
    document_count INT DEFAULT 0,
    segment_count INT DEFAULT 0,
    created_at DATETIME(6),
    updated_at DATETIME(6),
    vector_engine VARCHAR(32) NOT NULL DEFAULT 'SPRING_AI',
    native_migration_token VARCHAR(64),
    native_migration_until DATETIME(6),
    PRIMARY KEY (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

CREATE TABLE IF NOT EXISTS goodle_index_versions (
    id VARCHAR(64) NOT NULL,
    tenant_id VARCHAR(64) NOT NULL DEFAULT 'default',
    dataset_id VARCHAR(64) NOT NULL,
    version VARCHAR(128) NOT NULL,
    embedding_model_version VARCHAR(255),
    chunking_rule_version VARCHAR(255),
    content_checksum VARCHAR(64),
    status VARCHAR(32) NOT NULL,
    error_message LONGTEXT,
    document_count INT DEFAULT 0,
    segment_count INT DEFAULT 0,
    created_at DATETIME(6),
    updated_at DATETIME(6),
    vector_engine VARCHAR(32) NOT NULL DEFAULT 'SPRING_AI',
    PRIMARY KEY (id),
    UNIQUE KEY uk_index_version_dataset_version (tenant_id, dataset_id, version),
    KEY idx_index_version_status (tenant_id, dataset_id, status)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

CREATE TABLE IF NOT EXISTS goodle_documents (
    id VARCHAR(64) NOT NULL,
    tenant_id VARCHAR(64) NOT NULL DEFAULT 'default',
    dataset_id VARCHAR(64) NOT NULL,
    name VARCHAR(512),
    source_type VARCHAR(32),
    status VARCHAR(32),
    error_message LONGTEXT,
    word_count INT,
    segment_count INT,
    parser_name VARCHAR(64),
    media_type VARCHAR(255),
    page_count INT,
    block_count INT,
    parse_warnings_json LONGTEXT,
    parsed_document_json LONGTEXT,
    process_rule_json LONGTEXT,
    segments_modified BOOLEAN,
    source_data_base64 LONGTEXT,
    file_size BIGINT,
    source_checksum VARCHAR(64),
    enabled BOOLEAN DEFAULT TRUE,
    created_at DATETIME(6),
    updated_at DATETIME(6),
    PRIMARY KEY (id),
    KEY idx_doc_dataset (dataset_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

CREATE TABLE IF NOT EXISTS goodle_document_ingest_queue (
    document_id VARCHAR(64) NOT NULL,
    dataset_id VARCHAR(64) NOT NULL,
    tenant_id VARCHAR(64) NOT NULL DEFAULT 'default',
    user_id VARCHAR(128),
    filename VARCHAR(512),
    source_type VARCHAR(32),
    raw_text LONGTEXT,
    parsed_document_json LONGTEXT,
    retry_count INT DEFAULT 0,
    idempotency_key VARCHAR(255),
    status VARCHAR(32) DEFAULT 'READY',
    claimed_by VARCHAR(128),
    lease_expires_at DATETIME(6),
    next_attempt_at DATETIME(6),
    last_error LONGTEXT,
    created_at DATETIME(6),
    updated_at DATETIME(6),
    PRIMARY KEY (document_id),
    KEY idx_ingest_queue_dataset (dataset_id),
    UNIQUE KEY uk_ingest_idempotency (idempotency_key),
    KEY idx_ingest_claim (status, next_attempt_at, lease_expires_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

CREATE TABLE IF NOT EXISTS goodle_document_segments (
    id VARCHAR(64) NOT NULL,
    tenant_id VARCHAR(64) NOT NULL DEFAULT 'default',
    dataset_id VARCHAR(64) NOT NULL,
    document_id VARCHAR(64) NOT NULL,
    position INT,
    content LONGTEXT,
    token_count INT,
    metadata_json LONGTEXT,
    parent_id VARCHAR(64),
    vector_id VARCHAR(64),
    index_version_id VARCHAR(64),
    enabled BOOLEAN DEFAULT TRUE,
    hash VARCHAR(32),
    created_at DATETIME(6),
    updated_at DATETIME(6),
    PRIMARY KEY (id),
    KEY idx_segment_index_version (index_version_id),
    KEY idx_segment_dataset (dataset_id),
    KEY idx_segment_document (document_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

CREATE TABLE IF NOT EXISTS goodle_embeddings (
    id VARCHAR(64) NOT NULL,
    tenant_id VARCHAR(64) NOT NULL DEFAULT 'default',
    dataset_id VARCHAR(64) NOT NULL,
    content LONGTEXT,
    metadata_json LONGTEXT,
    embedding LONGTEXT,
    PRIMARY KEY (id),
    KEY idx_embeddings_dataset (dataset_id),
    KEY idx_embeddings_tenant_dataset (tenant_id, dataset_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

CREATE TABLE IF NOT EXISTS goodle_dataset_query (
    id VARCHAR(64) NOT NULL,
    tenant_id VARCHAR(64) NOT NULL DEFAULT 'default',
    dataset_id VARCHAR(64) NOT NULL,
    query LONGTEXT,
    method VARCHAR(32),
    top_k INT,
    results_json LONGTEXT,
    hit_count INT,
    latency_ms INT,
    created_at DATETIME(6),
    updated_at DATETIME(6),
    PRIMARY KEY (id),
    KEY idx_dataset_query_dataset (dataset_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

-- workflow-schema.sql

CREATE TABLE IF NOT EXISTS goodle_workflows (
    id VARCHAR(64) NOT NULL,
    tenant_id VARCHAR(64) NOT NULL DEFAULT 'default',
    app_id VARCHAR(64),
    name VARCHAR(255),
    description LONGTEXT,
    mode VARCHAR(32),
    graph LONGTEXT,
    version VARCHAR(32) DEFAULT 'draft',
    published BOOLEAN DEFAULT FALSE,
    features LONGTEXT,
    environment_variables LONGTEXT,
    conversation_variables LONGTEXT,
    output LONGTEXT,
    marked_name VARCHAR(255),
    marked_comment VARCHAR(1024),
    created_at DATETIME(6),
    updated_at DATETIME(6),
    PRIMARY KEY (id),
    KEY idx_workflow_app (app_id, version),
    KEY idx_workflow_tenant (tenant_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

CREATE TABLE IF NOT EXISTS goodle_workflow_runs (
    id VARCHAR(64) NOT NULL,
    tenant_id VARCHAR(64) NOT NULL DEFAULT 'default',
    workflow_id VARCHAR(64),
    conversation_id VARCHAR(255),
    status VARCHAR(32),
    inputs_json LONGTEXT,
    outputs_json LONGTEXT,
    steps_json LONGTEXT,
    error LONGTEXT,
    elapsed_millis BIGINT,
    created_at DATETIME(6),
    updated_at DATETIME(6),
    PRIMARY KEY (id),
    KEY idx_run_workflow (workflow_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

CREATE TABLE IF NOT EXISTS goodle_workflow_checkpoints (
    id VARCHAR(64) NOT NULL,
    tenant_id VARCHAR(64) NOT NULL DEFAULT 'default',
    run_id VARCHAR(64) NOT NULL,
    workflow_id VARCHAR(64),
    graph_version VARCHAR(64),
    graph_json LONGTEXT NOT NULL,
    inputs_json LONGTEXT,
    conversation_id VARCHAR(255),
    status VARCHAR(32) NOT NULL,
    node_states_json LONGTEXT,
    variable_pool_json LONGTEXT,
    branch_results_json LONGTEXT,
    iteration_cursors_json LONGTEXT,
    pending_nodes_json LONGTEXT,
    resume_node_id VARCHAR(255),
    interrupt_reason LONGTEXT,
    checkpoint_version BIGINT NOT NULL DEFAULT 0,
    lease_owner VARCHAR(255),
    lease_expires_at DATETIME(6),
    wait_type VARCHAR(64),
    correlation_key VARCHAR(255),
    resume_token_hash VARCHAR(128),
    input_schema_json LONGTEXT,
    wait_expires_at DATETIME(6),
    wake_at DATETIME(6),
    resumed_by VARCHAR(255),
    resumed_at DATETIME(6),
    created_at DATETIME(6),
    updated_at DATETIME(6),
    PRIMARY KEY (id),
    UNIQUE (tenant_id, run_id),
    KEY idx_workflow_checkpoint_lease (status, lease_expires_at),
    KEY idx_workflow_checkpoint_correlation (tenant_id, correlation_key, status)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

CREATE TABLE IF NOT EXISTS goodle_workflow_run_nodes (
    id VARCHAR(255) NOT NULL,
    tenant_id VARCHAR(64) NOT NULL DEFAULT 'default',
    run_id VARCHAR(64) NOT NULL,
    node_id VARCHAR(255) NOT NULL,
    node_type VARCHAR(64),
    status VARCHAR(32) NOT NULL,
    attempt INT NOT NULL DEFAULT 0,
    selected_handle VARCHAR(255),
    outputs_json LONGTEXT,
    error LONGTEXT,
    error_code VARCHAR(128),
    retryable BOOLEAN,
    idempotency_key VARCHAR(255),
    execution_mode VARCHAR(32),
    result_cache_policy VARCHAR(32),
    resumable BOOLEAN,
    started_at DATETIME(6),
    finished_at DATETIME(6),
    executor_instance VARCHAR(255),
    token_count BIGINT,
    cost VARCHAR(64),
    external_status INT,
    trace_id VARCHAR(128),
    span_id VARCHAR(128),
    checkpoint_version BIGINT,
    created_at DATETIME(6),
    updated_at DATETIME(6),
    PRIMARY KEY (id),
    UNIQUE (tenant_id, run_id, node_id),
    KEY idx_workflow_run_node_run (tenant_id, run_id, status)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

CREATE TABLE IF NOT EXISTS goodle_workflow_execution_events (
    id VARCHAR(64) NOT NULL,
    tenant_id VARCHAR(64) NOT NULL DEFAULT 'default',
    run_id VARCHAR(64) NOT NULL,
    node_id VARCHAR(255),
    event_type VARCHAR(64) NOT NULL,
    attempt INT,
    payload_json LONGTEXT,
    input_summary LONGTEXT,
    output_summary LONGTEXT,
    token_count BIGINT,
    cost VARCHAR(64),
    external_status INT,
    checkpoint_id VARCHAR(64),
    trace_id VARCHAR(128),
    span_id VARCHAR(128),
    executor_instance VARCHAR(255),
    created_at DATETIME(6),
    updated_at DATETIME(6),
    PRIMARY KEY (id),
    KEY idx_workflow_event_run (tenant_id, run_id, created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

CREATE TABLE IF NOT EXISTS goodle_workflow_resume_signals (
    id VARCHAR(64) NOT NULL,
    tenant_id VARCHAR(64) NOT NULL DEFAULT 'default',
    run_id VARCHAR(64) NOT NULL,
    event_id VARCHAR(255) NOT NULL,
    correlation_key VARCHAR(255),
    payload_hash VARCHAR(128),
    resumed_by VARCHAR(255),
    created_at DATETIME(6),
    updated_at DATETIME(6),
    PRIMARY KEY (id),
    UNIQUE (tenant_id, event_id),
    KEY idx_workflow_signal_run (tenant_id, run_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

CREATE TABLE IF NOT EXISTS goodle_human_interactions (
    id VARCHAR(64) NOT NULL,
    tenant_id VARCHAR(64) NOT NULL DEFAULT 'default',
    workflow_id VARCHAR(64),
    app_id VARCHAR(64),
    run_id VARCHAR(64) NOT NULL,
    node_id VARCHAR(255) NOT NULL,
    conversation_id VARCHAR(255),
    status VARCHAR(32) NOT NULL,
    title VARCHAR(255),
    description LONGTEXT,
    form_mode VARCHAR(32),
    presentation_mode VARCHAR(32),
    input_schema_json LONGTEXT,
    access_token_hash VARCHAR(128) NOT NULL,
    delivery_config_json LONGTEXT,
    submitted_values_json LONGTEXT,
    submitted_text LONGTEXT,
    submitted_by VARCHAR(255),
    short_code VARCHAR(16),
    channel_provider VARCHAR(64),
    channel_id VARCHAR(128),
    channel_connection_id VARCHAR(64),
    channel_target VARCHAR(255),
    channel_conversation_id VARCHAR(255),
    notification_message_id VARCHAR(255),
    expires_at DATETIME(6),
    submitted_at DATETIME(6),
    created_at DATETIME(6),
    updated_at DATETIME(6),
    PRIMARY KEY (id),
    UNIQUE (tenant_id, run_id, node_id),
    UNIQUE (access_token_hash),
    KEY idx_human_interaction_conversation (tenant_id, conversation_id, created_at),
    KEY idx_human_interaction_channel (tenant_id, channel_connection_id, channel_target, status, created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

-- agent-schema.sql

CREATE TABLE IF NOT EXISTS goodle_apps (
    id VARCHAR(64) NOT NULL,
    tenant_id VARCHAR(64) NOT NULL DEFAULT 'default',
    app_code VARCHAR(100),
    visibility VARCHAR(20) NOT NULL DEFAULT 'PRIVATE',
    name VARCHAR(255) NOT NULL,
    description VARCHAR(1024),
    icon VARCHAR(64),
    icon_background VARCHAR(32),
    icon_type VARCHAR(32),
    use_icon_as_answer_icon BOOLEAN DEFAULT FALSE,
    mode VARCHAR(32) DEFAULT 'agent',
    status VARCHAR(32) DEFAULT 'normal',
    is_public BOOLEAN DEFAULT FALSE,
    enable_site BOOLEAN DEFAULT FALSE,
    enable_api BOOLEAN DEFAULT FALSE,
    api_rpm INT DEFAULT 0,
    api_rph INT DEFAULT 0,
    published BOOLEAN DEFAULT TRUE,
    workflow_id VARCHAR(64),
    model_name VARCHAR(128),
    model_provider VARCHAR(64),
    created_at DATETIME(6),
    updated_at DATETIME(6),
    data_access_mode VARCHAR(20) NOT NULL DEFAULT 'ALL',
    PRIMARY KEY (id),
    KEY idx_apps_tenant_mode (tenant_id, mode),
    KEY idx_apps_published (published),
    UNIQUE KEY uk_apps_tenant_code (tenant_id, app_code)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

CREATE TABLE IF NOT EXISTS goodle_agent_versions (
    id VARCHAR(64) NOT NULL,
    tenant_id VARCHAR(64) NOT NULL,
    app_id VARCHAR(64) NOT NULL,
    version_number INT NOT NULL,
    status VARCHAR(32) NOT NULL DEFAULT 'ACTIVE',
    definition_json LONGTEXT NOT NULL,
    change_summary VARCHAR(1024),
    published_by VARCHAR(64),
    published_at DATETIME(6) NOT NULL,
    rollback_from_version_id VARCHAR(64),
    created_at DATETIME(6),
    updated_at DATETIME(6),
    PRIMARY KEY (id),
    UNIQUE (tenant_id, app_id, version_number),
    KEY idx_agent_versions_current (tenant_id, app_id, status, version_number)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

CREATE TABLE IF NOT EXISTS goodle_app_model_configs (
    id VARCHAR(64) NOT NULL,
    tenant_id VARCHAR(64) NOT NULL DEFAULT 'default',
    app_id VARCHAR(64) NOT NULL,
    model_provider VARCHAR(64),
    model_name VARCHAR(128),
    runtime_type VARCHAR(64) NOT NULL DEFAULT 'NATIVE',
    runtime_ref VARCHAR(255),
    model_json LONGTEXT,
    configs LONGTEXT,
    pre_prompt LONGTEXT,
    prompt_type VARCHAR(32) DEFAULT 'simple',
    chat_prompt_config LONGTEXT,
    completion_prompt_config LONGTEXT,
    opening_statement LONGTEXT,
    suggested_questions_json LONGTEXT,
    suggested_questions_after_answer LONGTEXT,
    more_like_this LONGTEXT,
    user_input_form_json LONGTEXT,
    agent_mode LONGTEXT,
    strategy VARCHAR(32),
    tool_names_json LONGTEXT,
    skill_ids_json LONGTEXT,
    approval_tools_json LONGTEXT,
    delegate_agent_ids_json LONGTEXT,
    max_iterations INT,
    max_model_calls INT,
    max_tool_calls INT,
    max_total_tokens BIGINT,
    memory_enabled BOOLEAN DEFAULT TRUE,
    memory_window INT,
    dataset_ids_json LONGTEXT,
    dataset_configs_json LONGTEXT,
    file_upload_json LONGTEXT,
    external_data_tools LONGTEXT,
    retriever_resource LONGTEXT,
    dataset_query_variable VARCHAR(255),
    speech_to_text LONGTEXT,
    text_to_speech LONGTEXT,
    sensitive_word_avoidance LONGTEXT,
    created_at DATETIME(6),
    updated_at DATETIME(6),
    PRIMARY KEY (id),
    KEY idx_app_model_config_app (app_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

CREATE TABLE IF NOT EXISTS goodle_app_annotations (
    id VARCHAR(64) NOT NULL,
    tenant_id VARCHAR(64) NOT NULL DEFAULT 'default',
    app_id VARCHAR(64) NOT NULL,
    question LONGTEXT,
    content LONGTEXT,
    hit_count INT DEFAULT 0,
    enabled BOOLEAN DEFAULT TRUE,
    created_at DATETIME(6),
    updated_at DATETIME(6),
    PRIMARY KEY (id),
    KEY idx_annotation_app (app_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

CREATE TABLE IF NOT EXISTS goodle_app_annotation_settings (
    id VARCHAR(64) NOT NULL,
    tenant_id VARCHAR(64) NOT NULL DEFAULT 'default',
    app_id VARCHAR(64) NOT NULL,
    score_threshold DOUBLE,
    embedding_model_id VARCHAR(64),
    enabled BOOLEAN DEFAULT FALSE,
    created_at DATETIME(6),
    updated_at DATETIME(6),
    PRIMARY KEY (id),
    KEY idx_annotation_setting_app (app_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

CREATE TABLE IF NOT EXISTS goodle_conversations (
    id VARCHAR(255) NOT NULL,
    tenant_id VARCHAR(64) NOT NULL DEFAULT 'default',
    app_id VARCHAR(64) NOT NULL,
    name VARCHAR(255),
    summary LONGTEXT,
    introduction LONGTEXT,
    from_source VARCHAR(32),
    from_end_user_id VARCHAR(64),
    from_account_id VARCHAR(64),
    status VARCHAR(32) DEFAULT 'normal',
    pinned BOOLEAN DEFAULT FALSE,
    created_at DATETIME(6),
    updated_at DATETIME(6),
    PRIMARY KEY (id),
    KEY idx_conversation_app (app_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

CREATE TABLE IF NOT EXISTS goodle_runs (
    id VARCHAR(64) NOT NULL,
    tenant_id VARCHAR(64) NOT NULL DEFAULT 'default',
    agent_id VARCHAR(64) NOT NULL,
    conversation_id VARCHAR(255),
    status VARCHAR(32) NOT NULL,
    definition_json LONGTEXT,
    request_json LONGTEXT,
    response_json LONGTEXT,
    error LONGTEXT,
    version BIGINT NOT NULL DEFAULT 0,
    event_sequence BIGINT NOT NULL DEFAULT 0,
    started_at DATETIME(6),
    finished_at DATETIME(6),
    created_at DATETIME(6),
    updated_at DATETIME(6),
    PRIMARY KEY (id),
    KEY idx_agent_run_agent_created (agent_id, created_at),
    KEY idx_agent_run_conversation (conversation_id),
    KEY idx_agent_run_status (status)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

CREATE TABLE IF NOT EXISTS goodle_run_events (
    id VARCHAR(64) NOT NULL,
    tenant_id VARCHAR(64) NOT NULL DEFAULT 'default',
    run_id VARCHAR(64) NOT NULL,
    sequence_no BIGINT NOT NULL,
    event_type VARCHAR(64) NOT NULL,
    payload_json LONGTEXT,
    created_at DATETIME(6),
    updated_at DATETIME(6),
    PRIMARY KEY (id),
    UNIQUE (run_id, sequence_no),
    KEY idx_agent_run_event_stream (run_id, sequence_no)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

CREATE TABLE IF NOT EXISTS goodle_api_tokens (
    id VARCHAR(64) NOT NULL,
    tenant_id VARCHAR(64) NOT NULL DEFAULT 'default',
    app_id VARCHAR(64) NOT NULL,
    type VARCHAR(32) DEFAULT 'app',
    name VARCHAR(255),
    token VARCHAR(128) NOT NULL,
    last_used_at DATETIME(6),
    created_at DATETIME(6),
    updated_at DATETIME(6),
    PRIMARY KEY (id),
    KEY idx_api_token_app (app_id),
    KEY idx_api_token_value (token)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

CREATE TABLE IF NOT EXISTS goodle_app_sites (
    id VARCHAR(64) NOT NULL,
    tenant_id VARCHAR(64) NOT NULL DEFAULT 'default',
    app_id VARCHAR(64) NOT NULL,
    title VARCHAR(255),
    icon VARCHAR(64),
    icon_background VARCHAR(32),
    icon_type VARCHAR(32),
    description LONGTEXT,
    default_language VARCHAR(16),
    copyright VARCHAR(255),
    privacy_policy LONGTEXT,
    custom_disclaimer LONGTEXT,
    code VARCHAR(32),
    chat_color_theme LONGTEXT,
    chat_color_theme_inverted BOOLEAN DEFAULT FALSE,
    show_workflow_steps BOOLEAN DEFAULT FALSE,
    use_icon_as_answer_icon BOOLEAN DEFAULT FALSE,
    status VARCHAR(32) DEFAULT 'normal',
    created_at DATETIME(6),
    updated_at DATETIME(6),
    PRIMARY KEY (id),
    KEY idx_app_site_app (app_id),
    KEY idx_app_site_code (code)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

CREATE TABLE IF NOT EXISTS goodle_tags (
    id VARCHAR(64) NOT NULL,
    tenant_id VARCHAR(64) NOT NULL DEFAULT 'default',
    type VARCHAR(32) DEFAULT 'app',
    name VARCHAR(255),
    created_at DATETIME(6),
    updated_at DATETIME(6),
    PRIMARY KEY (id),
    KEY idx_tag_tenant_type (tenant_id, type)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

CREATE TABLE IF NOT EXISTS goodle_tag_bindings (
    id VARCHAR(64) NOT NULL,
    tenant_id VARCHAR(64) NOT NULL DEFAULT 'default',
    tag_id VARCHAR(64) NOT NULL,
    target_id VARCHAR(64) NOT NULL,
    target_type VARCHAR(32) DEFAULT 'app',
    created_at DATETIME(6),
    updated_at DATETIME(6),
    PRIMARY KEY (id),
    KEY idx_tag_binding_target (target_id, target_type),
    KEY idx_tag_binding_tag (tag_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

CREATE TABLE IF NOT EXISTS goodle_app_permissions (
    id VARCHAR(64) NOT NULL PRIMARY KEY,
    tenant_id VARCHAR(64) NOT NULL DEFAULT 'default',
    app_id VARCHAR(64) NOT NULL,
    subject_type VARCHAR(20) NOT NULL CHECK (subject_type IN ('USER', 'ROLE', 'DEPARTMENT')),
    subject_id VARCHAR(128) NOT NULL,
    include_descendants BOOLEAN NOT NULL DEFAULT FALSE,
    created_at DATETIME(6),
    updated_at DATETIME(6),
    CONSTRAINT uk_app_permission_subject UNIQUE (tenant_id, app_id, subject_type, subject_id),
    CONSTRAINT ck_app_permission_descendants CHECK (subject_type = 'DEPARTMENT' OR include_descendants = FALSE),
    KEY idx_app_permission_subject (tenant_id, subject_type, subject_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

-- agentscope-schema.sql

-- The original composite key exceeds the InnoDB key limit under utf8mb4.
-- Index the full session digest for uniqueness and retain the original session for exact lookups.
CREATE TABLE IF NOT EXISTS agent_scope_state (
    user_id VARCHAR(512) NOT NULL,
    session_id VARCHAR(512) NOT NULL,
    state_key VARCHAR(128) NOT NULL,
    payload_json LONGTEXT NOT NULL,
    list_value BOOLEAN NOT NULL,
    version BIGINT NOT NULL,
    row_id BIGINT UNSIGNED NOT NULL AUTO_INCREMENT INVISIBLE,
    session_digest BINARY(32) GENERATED ALWAYS AS (UNHEX(SHA2(session_id, 256))) STORED INVISIBLE,
    PRIMARY KEY (row_id),
    UNIQUE KEY uk_scope_state (user_id, session_digest, state_key),
    KEY idx_scope_session (user_id, session_id(192))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

-- skill-schema.sql

CREATE TABLE IF NOT EXISTS goodle_skills (
    id VARCHAR(64) NOT NULL,
    tenant_id VARCHAR(64) NOT NULL DEFAULT 'default',
    code VARCHAR(100) NOT NULL,
    name VARCHAR(255) NOT NULL,
    description VARCHAR(1024),
    instructions LONGTEXT NOT NULL,
    status VARCHAR(20) NOT NULL DEFAULT 'DRAFT',
    tool_names_json LONGTEXT,
    version BIGINT NOT NULL DEFAULT 1,
    created_at DATETIME(6),
    updated_at DATETIME(6),
    package_hash VARCHAR(64),
    script LONGTEXT,
    PRIMARY KEY (id),
    UNIQUE (tenant_id, code),
    KEY idx_skills_tenant_status (tenant_id, status)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

-- memory-schema.sql

CREATE TABLE IF NOT EXISTS goodle_memories (
    id VARCHAR(64) PRIMARY KEY,
    tenant_id VARCHAR(64) NOT NULL DEFAULT 'default',
    owner_id VARCHAR(64),
    conversation_id VARCHAR(255),
    tier VARCHAR(32) NOT NULL,
    role VARCHAR(32) NOT NULL,
    content LONGTEXT NOT NULL,
    importance DOUBLE NOT NULL DEFAULT 0.5,
    expires_at DATETIME(6),
    access_count INT NOT NULL DEFAULT 0,
    created_at DATETIME(6) DEFAULT CURRENT_TIMESTAMP(6),
    updated_at DATETIME(6) DEFAULT CURRENT_TIMESTAMP(6),
    metadata_json LONGTEXT DEFAULT ('{}'),
    fact_key VARCHAR(512),
    last_accessed_at DATETIME(6),
    deleted BOOLEAN NOT NULL DEFAULT FALSE,
    index_pending BOOLEAN NOT NULL DEFAULT TRUE,
    sequence_no BIGINT NOT NULL AUTO_INCREMENT,
    source_app_id VARCHAR(128),
    source_conversation_id VARCHAR(255),
    KEY idx_memory_sequence (sequence_no),
    KEY idx_agent_memories_scope (tenant_id, owner_id, conversation_id, tier, created_at),
    KEY idx_agent_memories_expiry (expires_at),
    KEY idx_memory_source_conversation (tenant_id, owner_id, source_conversation_id),
    KEY idx_memory_source_app (tenant_id, source_app_id, tier, created_at),
    UNIQUE KEY idx_memory_person_fact (tenant_id, owner_id, fact_key),
    KEY idx_memory_index_pending (index_pending, updated_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

-- trigger-schema.sql

CREATE TABLE IF NOT EXISTS goodle_app_triggers (
    id VARCHAR(64) NOT NULL,
    tenant_id VARCHAR(64) NOT NULL DEFAULT 'default',
    user_id VARCHAR(64),
    name VARCHAR(255),
    type VARCHAR(32),
    enabled BOOLEAN DEFAULT TRUE,
    target_type VARCHAR(32),
    target_id VARCHAR(64),
    config_json LONGTEXT,
    next_fire_at DATETIME(6),
    last_fire_at DATETIME(6),
    lock_until DATETIME(6),
    lock_owner VARCHAR(128),
    fire_count BIGINT NOT NULL DEFAULT 0,
    created_at DATETIME(6),
    updated_at DATETIME(6),
    PRIMARY KEY (id),
    KEY idx_trigger_type (type, enabled),
    KEY idx_trigger_due (enabled, type, next_fire_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

CREATE TABLE IF NOT EXISTS goodle_trigger_invocations (
    id VARCHAR(64) NOT NULL,
    tenant_id VARCHAR(64) NOT NULL DEFAULT 'default',
    trigger_id VARCHAR(64) NOT NULL,
    source VARCHAR(32),
    conversation_id VARCHAR(128),
    status VARCHAR(32),
    payload_json LONGTEXT,
    run_id VARCHAR(64),
    outputs_json LONGTEXT,
    error LONGTEXT,
    replay_of VARCHAR(64),
    created_at DATETIME(6),
    updated_at DATETIME(6),
    PRIMARY KEY (id),
    KEY idx_invocation_trigger (trigger_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

-- observability-schema.sql

CREATE TABLE IF NOT EXISTS goodle_llm_calls (
    id VARCHAR(64) NOT NULL,
    tenant_id VARCHAR(64) NOT NULL DEFAULT 'default',
    app_id VARCHAR(64),
    provider VARCHAR(128),
    model VARCHAR(255),
    prompt_tokens INT,
    completion_tokens INT,
    total_tokens INT,
    cost_micros BIGINT,
    latency_ms BIGINT,
    success BOOLEAN,
    error_type VARCHAR(255),
    created_at DATETIME(6),
    updated_at DATETIME(6),
    conversation_id VARCHAR(255),
    run_id VARCHAR(64),
    node_id VARCHAR(255),
    input_json LONGTEXT,
    output_json LONGTEXT,
    PRIMARY KEY (id),
    KEY idx_llm_call_model (model),
    KEY idx_llm_call_created (created_at),
    KEY idx_llm_call_app_created (tenant_id, app_id, created_at),
    KEY idx_llm_call_run (tenant_id, app_id, run_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

-- connector-schema.sql

CREATE TABLE IF NOT EXISTS agent_connector_installation (
    id VARCHAR(64) PRIMARY KEY,
    tenant_id VARCHAR(64) NOT NULL DEFAULT 'default',
    provider VARCHAR(64) NOT NULL,
    connector_id VARCHAR(255) NOT NULL,
    version VARCHAR(64),
    source VARCHAR(32),
    enabled BOOLEAN NOT NULL DEFAULT TRUE,
    trust_level VARCHAR(32) NOT NULL DEFAULT 'UNTRUSTED',
    manifest_json LONGTEXT,
    config_schema_json LONGTEXT,
    created_at DATETIME(6) DEFAULT CURRENT_TIMESTAMP(6),
    updated_at DATETIME(6) DEFAULT CURRENT_TIMESTAMP(6),
    UNIQUE (tenant_id, provider, connector_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

CREATE TABLE IF NOT EXISTS agent_connector_connection (
    id VARCHAR(64) PRIMARY KEY,
    tenant_id VARCHAR(64) NOT NULL DEFAULT 'default',
    installation_id VARCHAR(64) NOT NULL,
    name VARCHAR(255) NOT NULL,
    encrypted_credentials LONGTEXT,
    encrypted_config LONGTEXT,
    status VARCHAR(32) NOT NULL DEFAULT 'DISCONNECTED',
    expires_at DATETIME(6),
    last_tested_at DATETIME(6),
    created_at DATETIME(6) DEFAULT CURRENT_TIMESTAMP(6),
    updated_at DATETIME(6) DEFAULT CURRENT_TIMESTAMP(6),
    default_connection BOOLEAN,
    UNIQUE KEY uk_connector_default (tenant_id, installation_id, default_connection)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

CREATE TABLE IF NOT EXISTS agent_connector_execution (
    id VARCHAR(64) PRIMARY KEY,
    tenant_id VARCHAR(64) NOT NULL DEFAULT 'default',
    provider VARCHAR(64) NOT NULL,
    connector_id VARCHAR(255) NOT NULL,
    action_id VARCHAR(255) NOT NULL,
    installation_id VARCHAR(64),
    connection_id VARCHAR(64),
    runtime_node_id VARCHAR(128),
    agent_id VARCHAR(64),
    workflow_id VARCHAR(64),
    run_id VARCHAR(64),
    node_id VARCHAR(64),
    status VARCHAR(32) NOT NULL,
    duration_ms BIGINT,
    attempts INT NOT NULL DEFAULT 1,
    error_code VARCHAR(128),
    error_message LONGTEXT,
    created_at DATETIME(6) DEFAULT CURRENT_TIMESTAMP(6)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

-- channel-schema.sql

CREATE TABLE IF NOT EXISTS agent_channel_connection (
    id VARCHAR(64) PRIMARY KEY,
    tenant_id VARCHAR(64) NOT NULL DEFAULT 'default',
    owner_type VARCHAR(32) NOT NULL DEFAULT 'USER',
    owner_id VARCHAR(64) NOT NULL,
    provider VARCHAR(64) NOT NULL,
    channel_id VARCHAR(128) NOT NULL,
    name VARCHAR(255) NOT NULL,
    encrypted_credentials LONGTEXT,
    encrypted_config LONGTEXT,
    desired_status VARCHAR(32) NOT NULL DEFAULT 'ACTIVE',
    runtime_status VARCHAR(32) NOT NULL DEFAULT 'PENDING',
    runtime_account_id VARCHAR(64),
    runtime_node_id VARCHAR(128),
    agent_id VARCHAR(64),
    agent_version_id VARCHAR(64),
    runtime_metadata_json LONGTEXT,
    last_error LONGTEXT,
    last_tested_at DATETIME(6),
    config_version BIGINT NOT NULL DEFAULT 1,
    reconcile_attempts INT NOT NULL DEFAULT 0,
    next_reconcile_at DATETIME(6),
    reconcile_lease_until DATETIME(6),
    reconcile_lease_owner VARCHAR(128),
    created_at DATETIME(6) DEFAULT CURRENT_TIMESTAMP(6),
    updated_at DATETIME(6) DEFAULT CURRENT_TIMESTAMP(6),
    UNIQUE KEY ux_channel_connection_runtime_account (provider, runtime_node_id, channel_id, runtime_account_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

CREATE TABLE IF NOT EXISTS agent_channel_event (
    id VARCHAR(64) PRIMARY KEY,
    tenant_id VARCHAR(64) NOT NULL DEFAULT 'default',
    connection_id VARCHAR(64),
    owner_id VARCHAR(64),
    provider VARCHAR(64) NOT NULL,
    channel_id VARCHAR(128) NOT NULL,
    account_id VARCHAR(64) NOT NULL,
    message_id VARCHAR(255),
    sender_id VARCHAR(255),
    reply_target_id VARCHAR(255),
    conversation_id VARCHAR(255),
    reply_to_event_id VARCHAR(64),
    idempotency_key VARCHAR(128),
    platform_message_id VARCHAR(255),
    sender_type VARCHAR(32),
    sender_actor_id VARCHAR(64),
    direction VARCHAR(16) NOT NULL DEFAULT 'INBOUND',
    content LONGTEXT,
    message_type VARCHAR(32) NOT NULL DEFAULT 'TEXT',
    attachments_json LONGTEXT,
    content_json LONGTEXT,
    handled BOOLEAN NOT NULL DEFAULT FALSE,
    status VARCHAR(32) NOT NULL DEFAULT 'RECEIVED',
    reply_content LONGTEXT,
    duration_ms BIGINT,
    error_message LONGTEXT,
    attempts INT NOT NULL DEFAULT 0,
    next_attempt_at DATETIME(6),
    lease_until DATETIME(6),
    lease_owner VARCHAR(128),
    sent_at DATETIME(6),
    delivered_at DATETIME(6),
    event_time DATETIME(6),
    created_at DATETIME(6) DEFAULT CURRENT_TIMESTAMP(6),
    updated_at DATETIME(6) DEFAULT CURRENT_TIMESTAMP(6),
    runtime_node_id VARCHAR(128),
    UNIQUE KEY ux_channel_event_runtime_message (tenant_id, provider, runtime_node_id, channel_id, account_id, message_id),
    KEY idx_channel_event_reply_to (reply_to_event_id),
    UNIQUE KEY uk_channel_event_tenant_idempotency (tenant_id, idempotency_key),
    KEY idx_channel_event_outbox_due (direction, status, next_attempt_at, lease_until),
    UNIQUE KEY uk_channel_event_platform_message (provider, channel_id, account_id, platform_message_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

CREATE TABLE IF NOT EXISTS agent_tenant_agent_binding (
    id VARCHAR(64) PRIMARY KEY,
    tenant_id VARCHAR(64) NOT NULL,
    default_agent_id VARCHAR(64) NOT NULL,
    default_agent_version_id VARCHAR(64),
    fallback_agent_id VARCHAR(64),
    fallback_agent_version_id VARCHAR(64),
    routing_policy_version BIGINT NOT NULL DEFAULT 1,
    enabled BOOLEAN NOT NULL DEFAULT TRUE,
    created_at DATETIME(6) DEFAULT CURRENT_TIMESTAMP(6),
    updated_at DATETIME(6) DEFAULT CURRENT_TIMESTAMP(6),
    UNIQUE (tenant_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

CREATE TABLE IF NOT EXISTS agent_employee_agent_binding (
    id VARCHAR(64) PRIMARY KEY,
    tenant_id VARCHAR(64) NOT NULL,
    employee_id VARCHAR(64) NOT NULL,
    agent_id VARCHAR(64) NOT NULL,
    agent_version_id VARCHAR(64),
    routing_policy_version BIGINT NOT NULL DEFAULT 1,
    enabled BOOLEAN NOT NULL DEFAULT TRUE,
    created_at DATETIME(6) DEFAULT CURRENT_TIMESTAMP(6),
    updated_at DATETIME(6) DEFAULT CURRENT_TIMESTAMP(6),
    UNIQUE (tenant_id, employee_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

CREATE TABLE IF NOT EXISTS agent_channel_identity (
    id VARCHAR(64) PRIMARY KEY,
    tenant_id VARCHAR(64) NOT NULL,
    provider VARCHAR(64) NOT NULL,
    channel_id VARCHAR(128) NOT NULL,
    account_id VARCHAR(64) NOT NULL,
    external_user_id VARCHAR(255) NOT NULL,
    enterprise_user_id VARCHAR(64) NOT NULL,
    verification_status VARCHAR(32) NOT NULL DEFAULT 'VERIFIED',
    enabled BOOLEAN NOT NULL DEFAULT TRUE,
    created_at DATETIME(6) DEFAULT CURRENT_TIMESTAMP(6),
    updated_at DATETIME(6) DEFAULT CURRENT_TIMESTAMP(6),
    UNIQUE (tenant_id, provider, channel_id, account_id, external_user_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

CREATE TABLE IF NOT EXISTS agent_external_identity (
    id VARCHAR(64) PRIMARY KEY,
    tenant_id VARCHAR(64) NOT NULL,
    platform VARCHAR(32) NOT NULL,
    platform_tenant_id VARCHAR(128) NOT NULL,
    external_user_id VARCHAR(255) NOT NULL,
    enterprise_user_id VARCHAR(64) NOT NULL,
    verification_status VARCHAR(32) NOT NULL DEFAULT 'VERIFIED',
    binding_method VARCHAR(64) NOT NULL,
    enabled BOOLEAN NOT NULL DEFAULT TRUE,
    bound_at DATETIME(6),
    last_login_at DATETIME(6),
    created_at DATETIME(6) DEFAULT CURRENT_TIMESTAMP(6),
    updated_at DATETIME(6) DEFAULT CURRENT_TIMESTAMP(6),
    UNIQUE (tenant_id, platform, platform_tenant_id, external_user_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

CREATE TABLE IF NOT EXISTS agent_channel_audit (
    id VARCHAR(64) PRIMARY KEY,
    tenant_id VARCHAR(64) NOT NULL,
    actor_id VARCHAR(64),
    actor_name VARCHAR(255),
    principal_type VARCHAR(32) NOT NULL,
    action VARCHAR(64) NOT NULL,
    resource_type VARCHAR(64) NOT NULL,
    resource_id VARCHAR(255),
    outcome VARCHAR(32) NOT NULL,
    details_json LONGTEXT,
    created_at DATETIME(6) DEFAULT CURRENT_TIMESTAMP(6),
    updated_at DATETIME(6) DEFAULT CURRENT_TIMESTAMP(6),
    KEY idx_channel_audit_tenant_created (tenant_id, created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

CREATE TABLE IF NOT EXISTS agent_channel_conversation (
    id VARCHAR(64) PRIMARY KEY,
    tenant_id VARCHAR(64) NOT NULL,
    connection_id VARCHAR(64) NOT NULL,
    owner_id VARCHAR(64),
    provider VARCHAR(64) NOT NULL,
    channel_id VARCHAR(128) NOT NULL,
    account_id VARCHAR(64) NOT NULL,
    conversation_id VARCHAR(255) NOT NULL,
    agent_id VARCHAR(64),
    agent_version_id VARCHAR(64),
    agent_route_reason VARCHAR(255),
    routing_policy_version BIGINT NOT NULL DEFAULT 1,
    status VARCHAR(32) NOT NULL DEFAULT 'BOT_ACTIVE',
    agent_paused BOOLEAN NOT NULL DEFAULT FALSE,
    assignee_id VARCHAR(64),
    assignee_name VARCHAR(255),
    assignment_group VARCHAR(128),
    handoff_requested_at DATETIME(6),
    claimed_at DATETIME(6),
    closed_at DATETIME(6),
    last_message_at DATETIME(6),
    last_event_id VARCHAR(64),
    last_message_preview VARCHAR(512),
    unread_count INT NOT NULL DEFAULT 0,
    sla_due_at DATETIME(6),
    sla_reminder_stage INT NOT NULL DEFAULT 0,
    sla_reminded_at DATETIME(6),
    sla_reminder_lease_until DATETIME(6),
    sla_reminder_lease_owner VARCHAR(160),
    lock_version BIGINT NOT NULL DEFAULT 1,
    created_at DATETIME(6) DEFAULT CURRENT_TIMESTAMP(6),
    updated_at DATETIME(6) DEFAULT CURRENT_TIMESTAMP(6),
    UNIQUE (tenant_id, connection_id, conversation_id),
    KEY idx_channel_conversation_queue (tenant_id, status, sla_due_at, last_message_at),
    KEY idx_channel_conversation_assignee (tenant_id, assignee_id, status),
    KEY idx_channel_conversation_sla_reminder (status, sla_due_at, sla_reminder_stage, sla_reminder_lease_until)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

-- artifact-schema.sql

CREATE TABLE IF NOT EXISTS generated_artifact (
    id VARCHAR(64) PRIMARY KEY,
    tenant_id VARCHAR(128) NOT NULL,
    owner_id VARCHAR(128) NOT NULL,
    conversation_id VARCHAR(256) NOT NULL,
    execution_id VARCHAR(256) NOT NULL,
    run_id VARCHAR(256),
    node_id VARCHAR(128),
    source VARCHAR(128) NOT NULL,
    title VARCHAR(512) NOT NULL,
    filename VARCHAR(512) NOT NULL,
    kind VARCHAR(32) NOT NULL,
    mime_type VARCHAR(128) NOT NULL,
    source_url LONGTEXT NOT NULL,
    bucket VARCHAR(128),
    object_key VARCHAR(512),
    byte_size BIGINT NOT NULL DEFAULT 0,
    status VARCHAR(32) NOT NULL,
    attempts INT NOT NULL DEFAULT 0,
    next_attempt BIGINT NOT NULL,
    created_at BIGINT NOT NULL,
    updated_at BIGINT NOT NULL,
    error_code VARCHAR(128),
    storage_provider VARCHAR(64) NOT NULL DEFAULT 'minio',
    object_url LONGTEXT,
    app_code VARCHAR(100),
    dedup_key VARCHAR(64),
    KEY idx_artifact_owner (tenant_id, owner_id, created_at),
    KEY idx_artifact_queue (status, next_attempt),
    UNIQUE KEY uk_artifact_dedup (dedup_key)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

CREATE TABLE IF NOT EXISTS artifact_generation (
    id VARCHAR(64) PRIMARY KEY,
    tenant_id VARCHAR(128) NOT NULL,
    owner_id VARCHAR(128) NOT NULL,
    execution_id VARCHAR(256) NOT NULL,
    source VARCHAR(256) NOT NULL,
    request_hash VARCHAR(64) NOT NULL,
    output_json LONGTEXT NOT NULL,
    created_at BIGINT NOT NULL,
    dedup_key VARCHAR(64),
    UNIQUE KEY uk_artifact_generation_dedup (dedup_key)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

CREATE TABLE IF NOT EXISTS digital_human_material (
    tenant_id VARCHAR(128) NOT NULL,
    owner_id VARCHAR(128) NOT NULL,
    artifact_id VARCHAR(64) NOT NULL,
    name VARCHAR(80) NOT NULL,
    created_at BIGINT NOT NULL,
    updated_at BIGINT NOT NULL,
    FOREIGN KEY (artifact_id) REFERENCES generated_artifact(id) ON DELETE CASCADE,
    PRIMARY KEY (tenant_id, owner_id, artifact_id),
    KEY idx_digital_human_material_owner (tenant_id, owner_id, updated_at, artifact_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

-- Keep full-length IDs in the slot key via digests. Only non-unique lookup indexes use prefixes.
CREATE TABLE IF NOT EXISTS chat_artifact_ref (
    ref_id VARCHAR(36) PRIMARY KEY,
    document_id VARCHAR(36) NOT NULL,
    version_no INT NOT NULL,
    base_ref_id VARCHAR(36),
    tenant_id VARCHAR(128) NOT NULL,
    owner_id VARCHAR(128) NOT NULL,
    app_id VARCHAR(256) NOT NULL,
    conversation_id VARCHAR(256) NOT NULL,
    turn_id VARCHAR(256) NOT NULL,
    slot_no INT NOT NULL,
    artifact_id VARCHAR(64),
    renderer VARCHAR(128) NOT NULL,
    title VARCHAR(512) NOT NULL,
    request_hash VARCHAR(64) NOT NULL,
    recall_enabled BOOLEAN NOT NULL DEFAULT FALSE,
    created_at BIGINT NOT NULL,
    reply_run_id VARCHAR(256),
    reply_body LONGTEXT,
    reply_order BIGINT,
    conversation_digest BINARY(32) GENERATED ALWAYS AS (UNHEX(SHA2(conversation_id, 256))) STORED INVISIBLE,
    turn_digest BINARY(32) GENERATED ALWAYS AS (UNHEX(SHA2(turn_id, 256))) STORED INVISIBLE,
    FOREIGN KEY (artifact_id) REFERENCES generated_artifact(id),
    UNIQUE KEY uk_chat_artifact_slot (tenant_id, owner_id, app_id, conversation_digest, turn_digest, slot_no),
    UNIQUE (document_id, version_no),
    KEY idx_chat_artifact_recent (tenant_id, owner_id, app_id, conversation_id(240), recall_enabled, created_at),
    KEY idx_chat_artifact_reply (tenant_id, app_id, conversation_id(128), owner_id, reply_run_id(128))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

-- evaluation-schema.sql

CREATE TABLE IF NOT EXISTS goodle_eval_sets (
    id VARCHAR(64) PRIMARY KEY,
    tenant_id VARCHAR(128) NOT NULL,
    created_by VARCHAR(128) NOT NULL,
    name VARCHAR(160) NOT NULL,
    description LONGTEXT NOT NULL,
    revision INT NOT NULL,
    case_count INT NOT NULL,
    draft_json LONGTEXT NOT NULL,
    created_at BIGINT NOT NULL,
    updated_at BIGINT NOT NULL,
    KEY goodle_eval_owner_sets (tenant_id, created_by, updated_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

CREATE TABLE IF NOT EXISTS goodle_eval_set_versions (
    id VARCHAR(64) PRIMARY KEY,
    tenant_id VARCHAR(128) NOT NULL,
    created_by VARCHAR(128) NOT NULL,
    set_id VARCHAR(64) NOT NULL,
    version_no INT NOT NULL,
    case_count INT NOT NULL,
    content_hash VARCHAR(64) NOT NULL,
    created_at BIGINT NOT NULL,
    UNIQUE (tenant_id, set_id, version_no)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

CREATE TABLE IF NOT EXISTS goodle_eval_cases (
    tenant_id VARCHAR(128) NOT NULL,
    version_id VARCHAR(64) NOT NULL,
    case_key VARCHAR(160) NOT NULL,
    position_no INT NOT NULL,
    case_json LONGTEXT NOT NULL,
    PRIMARY KEY (tenant_id, version_id, case_key)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

CREATE TABLE IF NOT EXISTS goodle_eval_runs (
    id VARCHAR(64) PRIMARY KEY,
    tenant_id VARCHAR(128) NOT NULL,
    created_by VARCHAR(128) NOT NULL,
    request_id VARCHAR(128) NOT NULL,
    version_id VARCHAR(64) NOT NULL,
    parent_id VARCHAR(64),
    operation VARCHAR(24) NOT NULL,
    plan_json LONGTEXT NOT NULL,
    offline_json LONGTEXT,
    plan_hash VARCHAR(64) NOT NULL,
    target_hash VARCHAR(64) NOT NULL,
    status VARCHAR(24) NOT NULL,
    error_text LONGTEXT,
    planned_count INT NOT NULL,
    completed_count INT NOT NULL,
    summary_json LONGTEXT,
    baseline_by VARCHAR(128),
    baseline_at BIGINT,
    created_at BIGINT NOT NULL,
    updated_at BIGINT NOT NULL,
    lease_until BIGINT NOT NULL,
    UNIQUE (tenant_id, created_by, request_id),
    KEY goodle_eval_owner_runs (tenant_id, created_by, created_at),
    KEY goodle_eval_run_status (tenant_id, status, lease_until)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

CREATE TABLE IF NOT EXISTS goodle_eval_run_items (
    id VARCHAR(64) PRIMARY KEY,
    tenant_id VARCHAR(128) NOT NULL,
    run_id VARCHAR(64) NOT NULL,
    case_key VARCHAR(160) NOT NULL,
    repeat_no INT NOT NULL,
    status VARCHAR(24) NOT NULL,
    error_text LONGTEXT,
    observation_json LONGTEXT,
    source_item_id VARCHAR(64),
    started_at BIGINT,
    finished_at BIGINT,
    UNIQUE (tenant_id, run_id, case_key, repeat_no)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

CREATE TABLE IF NOT EXISTS goodle_eval_scores (
    tenant_id VARCHAR(128) NOT NULL,
    item_id VARCHAR(64) NOT NULL,
    score_json LONGTEXT NOT NULL,
    created_at BIGINT NOT NULL,
    PRIMARY KEY (tenant_id, item_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

CREATE TABLE IF NOT EXISTS goodle_eval_reviews (
    id VARCHAR(64) PRIMARY KEY,
    tenant_id VARCHAR(128) NOT NULL,
    item_id VARCHAR(64) NOT NULL,
    revision INT NOT NULL,
    decision VARCHAR(16) NOT NULL,
    reason LONGTEXT NOT NULL,
    created_by VARCHAR(128) NOT NULL,
    created_at BIGINT NOT NULL,
    UNIQUE (tenant_id, item_id, revision)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

-- organization-schema.sql

CREATE TABLE IF NOT EXISTS org_request (
    tenant_id VARCHAR(128) NOT NULL,
    user_id VARCHAR(128) NOT NULL,
    request_key VARCHAR(128) NOT NULL,
    digest VARCHAR(64) NOT NULL,
    resource_id VARCHAR(128) NOT NULL,
    created_at BIGINT NOT NULL,
    PRIMARY KEY (tenant_id, user_id, request_key)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

CREATE TABLE IF NOT EXISTS im_conversation (
    tenant_id VARCHAR(128) NOT NULL,
    id VARCHAR(128) NOT NULL,
    name VARCHAR(200) NOT NULL,
    kind VARCHAR(16) NOT NULL,
    owner_id VARCHAR(128) NOT NULL,
    agent_user_id VARCHAR(128),
    direct_key VARCHAR(64),
    last_seq BIGINT NOT NULL DEFAULT 0,
    updated_at BIGINT NOT NULL,
    PRIMARY KEY (tenant_id, id),
    UNIQUE (tenant_id, direct_key)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

CREATE TABLE IF NOT EXISTS im_member (
    tenant_id VARCHAR(128) NOT NULL,
    conversation_id VARCHAR(128) NOT NULL,
    user_id VARCHAR(128) NOT NULL,
    visible_from BIGINT NOT NULL,
    read_seq BIGINT NOT NULL,
    PRIMARY KEY (tenant_id, conversation_id, user_id),
    KEY ix_im_membership (tenant_id, user_id, conversation_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

CREATE TABLE IF NOT EXISTS im_message (
    tenant_id VARCHAR(128) NOT NULL,
    conversation_id VARCHAR(128) NOT NULL,
    id VARCHAR(128) NOT NULL,
    seq BIGINT NOT NULL,
    sender_id VARCHAR(128) NOT NULL,
    sender_name VARCHAR(256) NOT NULL,
    sender_type VARCHAR(16) NOT NULL,
    body LONGTEXT NOT NULL,
    reply_to_id VARCHAR(128),
    mentions LONGTEXT,
    work_item_id VARCHAR(128),
    created_at BIGINT NOT NULL,
    PRIMARY KEY (tenant_id, id),
    UNIQUE (tenant_id, conversation_id, seq)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

CREATE TABLE IF NOT EXISTS org_user_cursor (
    tenant_id VARCHAR(128) NOT NULL,
    user_id VARCHAR(128) NOT NULL,
    last_seq BIGINT NOT NULL,
    PRIMARY KEY (tenant_id, user_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

CREATE TABLE IF NOT EXISTS org_user_event (
    tenant_id VARCHAR(128) NOT NULL,
    user_id VARCHAR(128) NOT NULL,
    seq BIGINT NOT NULL,
    kind VARCHAR(24) NOT NULL,
    resource_id VARCHAR(128) NOT NULL,
    created_at BIGINT NOT NULL,
    PRIMARY KEY (tenant_id, user_id, seq)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

CREATE TABLE IF NOT EXISTS org_work_item (
    tenant_id VARCHAR(128) NOT NULL,
    id VARCHAR(128) NOT NULL,
    requester_user_id VARCHAR(128) NOT NULL,
    assignee_user_id VARCHAR(128),
    supervisor_id VARCHAR(128),
    status VARCHAR(32) NOT NULL,
    title VARCHAR(200) NOT NULL,
    description LONGTEXT NOT NULL,
    task_type VARCHAR(128) NOT NULL,
    assignment_json LONGTEXT NOT NULL,
    execution_mode VARCHAR(24) NOT NULL,
    result_schema LONGTEXT,
    result_json LONGTEXT,
    agent_run_id VARCHAR(128),
    conversation_id VARCHAR(128),
    message_id VARCHAR(128),
    parent_id VARCHAR(128),
    run_id VARCHAR(128),
    node_id VARCHAR(128),
    wait_id VARCHAR(128),
    version BIGINT NOT NULL,
    assignment_revision BIGINT NOT NULL,
    created_at BIGINT NOT NULL,
    updated_at BIGINT NOT NULL,
    due_at BIGINT,
    remind_at BIGINT,
    escalate_at BIGINT,
    accepted_at BIGINT,
    PRIMARY KEY (tenant_id, id),
    UNIQUE (tenant_id, run_id, node_id, wait_id),
    KEY ix_org_assignee (tenant_id, assignee_user_id, status, updated_at),
    KEY ix_org_requester (tenant_id, requester_user_id, updated_at),
    KEY ix_org_due (status, due_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

CREATE TABLE IF NOT EXISTS org_work_event (
    tenant_id VARCHAR(128) NOT NULL,
    work_item_id VARCHAR(128) NOT NULL,
    version BIGINT NOT NULL,
    action VARCHAR(40) NOT NULL,
    actor_id VARCHAR(128) NOT NULL,
    actor_name VARCHAR(256) NOT NULL,
    description LONGTEXT NOT NULL,
    assignment_revision BIGINT NOT NULL,
    assignee_user_id VARCHAR(128),
    created_at BIGINT NOT NULL,
    PRIMARY KEY (tenant_id, work_item_id, version)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

CREATE TABLE IF NOT EXISTS org_work_notice (
    tenant_id VARCHAR(128) NOT NULL,
    work_item_id VARCHAR(128) NOT NULL,
    kind VARCHAR(24) NOT NULL,
    description LONGTEXT NOT NULL,
    created_at BIGINT NOT NULL,
    PRIMARY KEY (tenant_id, work_item_id, kind)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

CREATE TABLE IF NOT EXISTS org_work_draft (
    tenant_id VARCHAR(128) NOT NULL,
    work_item_id VARCHAR(128) NOT NULL,
    user_id VARCHAR(128) NOT NULL,
    assignment_revision BIGINT NOT NULL,
    draft LONGTEXT NOT NULL,
    updated_at BIGINT NOT NULL,
    PRIMARY KEY (tenant_id, work_item_id, user_id, assignment_revision)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

CREATE TABLE IF NOT EXISTS org_job (
    tenant_id VARCHAR(128) NOT NULL,
    id VARCHAR(128) NOT NULL,
    kind VARCHAR(24) NOT NULL,
    user_id VARCHAR(128) NOT NULL,
    resource_id VARCHAR(128) NOT NULL,
    payload LONGTEXT NOT NULL,
    expected_version BIGINT NOT NULL,
    available_at BIGINT NOT NULL,
    lease_id VARCHAR(128),
    lease_until BIGINT,
    PRIMARY KEY (tenant_id, id),
    KEY ix_org_available (available_at, lease_until)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

CREATE TABLE IF NOT EXISTS org_worker (
    tenant_id VARCHAR(128) NOT NULL,
    user_id VARCHAR(128) NOT NULL,
    lease_id VARCHAR(128),
    lease_until BIGINT,
    PRIMARY KEY (tenant_id, user_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

CREATE TABLE IF NOT EXISTS org_work_attempt (
    tenant_id VARCHAR(128) NOT NULL,
    id VARCHAR(128) NOT NULL,
    work_item_id VARCHAR(128) NOT NULL,
    assignee_user_id VARCHAR(128) NOT NULL,
    expected_version BIGINT NOT NULL,
    agent_run_id VARCHAR(128),
    app_id VARCHAR(128),
    agent_version_id VARCHAR(128),
    policy_version BIGINT,
    status VARCHAR(32) NOT NULL,
    started_at BIGINT NOT NULL,
    finished_at BIGINT,
    PRIMARY KEY (tenant_id, id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

-- organization-agent-schema.sql

CREATE TABLE IF NOT EXISTS org_agent_policy (
    tenant_id VARCHAR(128) NOT NULL,
    user_id VARCHAR(128) NOT NULL,
    version BIGINT NOT NULL,
    policy_json LONGTEXT NOT NULL,
    chat_enabled BOOLEAN NOT NULL DEFAULT FALSE,
    updated_at BIGINT NOT NULL,
    PRIMARY KEY (tenant_id, user_id),
    KEY idx_org_agent_chat (tenant_id, chat_enabled)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

CREATE TABLE IF NOT EXISTS org_agent_policy_event (
    tenant_id VARCHAR(128) NOT NULL,
    user_id VARCHAR(128) NOT NULL,
    version BIGINT NOT NULL,
    policy_json LONGTEXT NOT NULL,
    created_at BIGINT NOT NULL,
    PRIMARY KEY (tenant_id, user_id, version)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

CREATE TABLE IF NOT EXISTS org_skill_evidence (
    tenant_id VARCHAR(128) NOT NULL,
    user_id VARCHAR(128) NOT NULL,
    task_id VARCHAR(128) NOT NULL,
    source VARCHAR(32) NOT NULL,
    skill VARCHAR(128) NOT NULL,
    contribution VARCHAR(32) NOT NULL,
    run_id VARCHAR(128),
    created_at BIGINT NOT NULL,
    PRIMARY KEY (tenant_id, user_id, task_id, source, skill),
    KEY idx_org_evidence_recent (tenant_id, user_id, created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

-- organization-launch-schema.sql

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
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

-- plugin-video-schema.sql

CREATE TABLE IF NOT EXISTS plugin_video_task (
    id VARCHAR(64) PRIMARY KEY,
    invocation_key VARCHAR(64) NOT NULL UNIQUE,
    tenant_id VARCHAR(128) NOT NULL,
    owner_id VARCHAR(128),
    request_hash VARCHAR(64) NOT NULL,
    endpoint_cipher LONGTEXT NOT NULL,
    vendor_task_id VARCHAR(255),
    status VARCHAR(32) NOT NULL,
    result_json LONGTEXT,
    last_error VARCHAR(128),
    cancel_requested INT NOT NULL DEFAULT 0,
    attempts INT NOT NULL DEFAULT 0,
    next_poll_at DATETIME(6) NOT NULL,
    deadline_at DATETIME(6) NOT NULL,
    lease_token VARCHAR(64),
    lease_until DATETIME(6),
    created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    updated_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    KEY idx_plugin_video_poll (status, next_poll_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

-- plugin-seedance-schema.sql

CREATE TABLE IF NOT EXISTS plugin_seedance_submission (
    invocation_key VARCHAR(64) PRIMARY KEY,
    request_hash VARCHAR(64) NOT NULL,
    task_id VARCHAR(255),
    created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

-- codex-schema.sql

CREATE TABLE IF NOT EXISTS codex_job (
    job_id VARCHAR(64) PRIMARY KEY,
    tenant_id VARCHAR(128) NOT NULL,
    owner_id VARCHAR(128) NOT NULL,
    client_id VARCHAR(128) NOT NULL,
    client_request_id VARCHAR(128) NOT NULL,
    target_id VARCHAR(128) NOT NULL,
    request_json LONGTEXT NOT NULL,
    origin_json LONGTEXT,
    status VARCHAR(32) NOT NULL,
    created_at BIGINT NOT NULL,
    deadline_at BIGINT NOT NULL,
    result_json LONGTEXT,
    error_json LONGTEXT,
    UNIQUE (tenant_id, client_id, client_request_id),
    KEY ix_codex_queue (tenant_id, target_id, status, created_at, job_id),
    KEY ix_codex_deadline (status, deadline_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

CREATE TABLE IF NOT EXISTS codex_attempt (
    attempt_id VARCHAR(64) PRIMARY KEY,
    job_id VARCHAR(64) NOT NULL UNIQUE,
    tenant_id VARCHAR(128) NOT NULL,
    target_id VARCHAR(128) NOT NULL,
    claim_request_id VARCHAR(128) NOT NULL,
    active_slot INT CHECK (active_slot = 1),
    lease_until BIGINT NOT NULL,
    lease_token VARCHAR(64),
    token_hash VARCHAR(64) NOT NULL,
    progress_message VARCHAR(512),
    receipt_hash VARCHAR(64),
    FOREIGN KEY (job_id) REFERENCES codex_job(job_id),
    UNIQUE (tenant_id, target_id, claim_request_id),
    UNIQUE (tenant_id, target_id, active_slot),
    KEY ix_codex_lease (active_slot, lease_until)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

CREATE TABLE IF NOT EXISTS codex_job_artifact (
    attempt_id VARCHAR(64) NOT NULL,
    slot VARCHAR(180) NOT NULL,
    sha256 VARCHAR(64) NOT NULL,
    artifact_id VARCHAR(128) UNIQUE,
    PRIMARY KEY (attempt_id, slot)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;

-- telemetry-schema.sql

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
    payload LONGTEXT NOT NULL,
    PRIMARY KEY (tenant_id, id),
    KEY telemetry_runs_trace (tenant_id, trace_id),
    KEY telemetry_runs_app (tenant_id, app_id, start_time)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;
