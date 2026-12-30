-- Side tables only. Existing review scopes, dispatch tasks and event records are not rewritten.
CREATE TABLE IF NOT EXISTS vls_device_review_flow (
    tenant_id varchar(64) NOT NULL,
    scope_key varchar(160) NOT NULL,
    model_id varchar(128) NOT NULL,
    flow_json longtext NOT NULL COMMENT 'Validated server snapshot of the suffix after the device model',
    PRIMARY KEY (tenant_id, scope_key, model_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;

CREATE TABLE IF NOT EXISTS vls_device_dispatch_review (
    request_id varchar(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    tenant_id varchar(64) NOT NULL,
    device_id varchar(128) NOT NULL,
    model_id varchar(128) NOT NULL COMMENT 'Wire algorithm identifier in the deployment command',
    model_name varchar(200) NOT NULL,
    operation_id varchar(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    base_revision bigint NOT NULL,
    applied_revision bigint NULL,
    flow_json longtext NULL,
    state varchar(16) NOT NULL COMMENT 'WAITING, APPLIED, CONFLICT or FAILED',
    created_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (request_id),
    KEY idx_dispatch_review_batch (tenant_id, device_id, operation_id, applied_revision),
    KEY idx_dispatch_review_waiting (state, created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;

CREATE TABLE IF NOT EXISTS vls_device_review_execution (
    task_id bigint NOT NULL,
    tenant_id varchar(64) NOT NULL,
    execution_scope varchar(80) NOT NULL,
    flow_json longtext NOT NULL COMMENT 'Immutable plan retained for just this event',
    trace_json longtext NOT NULL COMMENT 'Completed steps only, in order including the initial detection',
    small_run_id varchar(36) CHARACTER SET ascii COLLATE ascii_bin NULL,
    phase varchar(16) NOT NULL COMMENT 'READY, RUNNING, WAIT_GPU, DONE',
    retry_at bigint NOT NULL DEFAULT 0,
    lease_owner varchar(36) CHARACTER SET ascii COLLATE ascii_bin NULL,
    lease_until bigint NOT NULL DEFAULT 0,
    PRIMARY KEY (task_id),
    KEY idx_review_execution_scan (execution_scope, phase, retry_at, lease_until)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;
