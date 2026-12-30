ALTER TABLE vls_cloud_vision_rule
    ADD COLUMN deleted_at bigint NOT NULL DEFAULT 0,
    DROP INDEX uk_cloud_vision_rule,
    ADD UNIQUE KEY uk_cloud_vision_rule (tenant_id, actor_id, scope, fingerprint, deleted_at);

ALTER TABLE vls_cloud_device_binding
    ADD COLUMN deleted_at bigint NOT NULL DEFAULT 0,
    DROP INDEX uk_cloud_device_pair,
    ADD UNIQUE KEY uk_cloud_device_pair (tenant_id, actor_id, scope, camera_key, algorithm_id, deleted_at);
