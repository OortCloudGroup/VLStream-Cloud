ALTER TABLE vls_llm_review_scope
    ADD COLUMN provider_id bigint NULL COMMENT 'Explicit provider, null inherits review policy',
    ADD COLUMN prompt_template text NULL COMMENT 'Additional observation criteria for this scope';
