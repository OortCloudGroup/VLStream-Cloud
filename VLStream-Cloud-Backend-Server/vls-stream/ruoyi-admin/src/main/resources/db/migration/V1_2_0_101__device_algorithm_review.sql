-- Existing device settings continue to cover all structured events. An absent scope
-- still allows the normal algorithm / category matching rules.
ALTER TABLE vls_llm_review_scope
    ADD COLUMN device_mode varchar(12) NOT NULL DEFAULT 'ALL' COMMENT 'ALL, SELECTED or OFF for device scopes',
    ADD COLUMN revision bigint NOT NULL DEFAULT 1;

CREATE TABLE vls_llm_review_device_algorithm (
    tenant_id varchar(64) NOT NULL,
    scope_key varchar(160) NOT NULL,
    model_id varchar(128) NOT NULL COMMENT 'Exact model identifier reported by the device, including built-ins',
    model_name varchar(200) NULL,
    selected tinyint(1) NOT NULL DEFAULT 0,
    provider_id bigint NULL COMMENT 'NULL uses the explicit device provider',
    prompt_template text NULL,
    PRIMARY KEY (tenant_id, scope_key, model_id),
    KEY idx_device_review_provider (tenant_id, provider_id),
    CONSTRAINT fk_device_review_scope FOREIGN KEY (tenant_id, scope_key)
        REFERENCES vls_llm_review_scope (tenant_id, scope_key) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;
