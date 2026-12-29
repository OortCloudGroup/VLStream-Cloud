-- NULL keeps existing camera/algorithm bindings on the original YOLO-only path.
ALTER TABLE vls_cloud_device_binding
    ADD COLUMN review_provider_id BIGINT NULL COMMENT 'Explicit second-stage provider for this binding',
    ADD COLUMN review_prompt TEXT NULL COMMENT 'Additional criteria for this camera and algorithm';

ALTER TABLE vls_cloud_device_event
    ADD COLUMN review_task_id BIGINT NULL COMMENT 'Original second-stage task, retained after publication',
    ADD COLUMN review_pending TINYINT NOT NULL DEFAULT 0 COMMENT 'Formal event withheld until confirmation';
