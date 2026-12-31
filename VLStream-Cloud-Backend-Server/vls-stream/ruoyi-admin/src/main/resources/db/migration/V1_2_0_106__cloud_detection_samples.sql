-- Short-lived per-flow diagnostics. No changes to existing rule or event data.
CREATE TABLE IF NOT EXISTS vls_cloud_detection_sample (
    id BIGINT NOT NULL AUTO_INCREMENT,
    tenant_id VARCHAR(64) NOT NULL,
    actor_id VARCHAR(128) NOT NULL,
    scope VARCHAR(72) NOT NULL,
    flow_id VARCHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    revision INT NOT NULL,
    sample_key CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    finished_at BIGINT NOT NULL,
    needs_review TINYINT NOT NULL,
    detail_json TEXT NOT NULL,
    preview_slot CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NULL,
    preview_target VARCHAR(1024) NULL,
    preview_at BIGINT NULL,
    preview_ready TINYINT NOT NULL DEFAULT 0,
    preview_retry BIGINT NOT NULL DEFAULT 0,
    UNIQUE KEY uk_preview_slot (scope, preview_slot),
    KEY idx_preview_expiry (scope, preview_at),
    PRIMARY KEY (id),
    UNIQUE KEY uk_detection_sample (scope, sample_key),
    KEY idx_detection_history (tenant_id, scope, flow_id, finished_at, id),
    KEY idx_detection_expiry (scope, finished_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;
