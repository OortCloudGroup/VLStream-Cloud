-- Null parameters preserve existing algorithm decisions until a device override is saved.
ALTER TABLE vls_llm_review_scope
    ADD COLUMN decision_threshold decimal(5,4) NULL,
    ADD COLUMN max_retries int NULL;
ALTER TABLE vls_llm_review_device_algorithm
    ADD COLUMN decision_threshold decimal(5,4) NULL,
    ADD COLUMN max_retries int NULL;

-- Only server-side evidence is trusted. Bind cached results to this provider configuration.
ALTER TABLE vls_llm_provider
    ADD COLUMN visual_signature char(64) NULL,
    ADD COLUMN visual_input varchar(16) NULL,
    ADD COLUMN visual_checked_at bigint NULL;

ALTER TABLE vls_cloud_vision_rule
    ADD COLUMN input_mode varchar(16) NULL,
    ADD COLUMN delay_seconds int NOT NULL DEFAULT 0,
    ADD COLUMN missed_windows bigint NOT NULL DEFAULT 0;
