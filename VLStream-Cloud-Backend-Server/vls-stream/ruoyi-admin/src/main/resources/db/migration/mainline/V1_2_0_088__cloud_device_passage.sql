-- Directional crossings and successful observation minutes share the GPU outbox sequence.
CREATE TABLE IF NOT EXISTS vls_cloud_device_passage (
    run_id VARCHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    sequence_no BIGINT NOT NULL,
    tenant_id VARCHAR(64) COLLATE utf8mb4_bin NOT NULL,
    actor_id VARCHAR(128) COLLATE utf8mb4_bin NOT NULL,
    scope VARCHAR(72) COLLATE utf8mb4_bin NOT NULL,
    binding_id VARCHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    camera_name VARCHAR(255) NOT NULL,
    class_name VARCHAR(255) COLLATE utf8mb4_bin NOT NULL,
    record_kind ENUM('IN','OUT','OBSERVED') NOT NULL,
    detected_at BIGINT NOT NULL,
    PRIMARY KEY (run_id, sequence_no),
    KEY idx_passage_report (tenant_id, actor_id, scope, detected_at, binding_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='云端通行及真实采样分钟';
