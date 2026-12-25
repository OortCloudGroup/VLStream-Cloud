-- Keep provenance separate from editable display names and tags. Frozen versions retain it.
ALTER TABLE vls_annotation_image
    ADD COLUMN return_kind VARCHAR(24) NULL,
    ADD COLUMN augmentation VARCHAR(20) NULL,
    ADD COLUMN origin_sha256 CHAR(64) NULL,
    ADD COLUMN synthetic_review_id CHAR(36) NULL;

CREATE TABLE vls_synthetic_review (
    id CHAR(36) NOT NULL PRIMARY KEY,
    tenant_id VARCHAR(64) NOT NULL,
    dataset_id BIGINT NOT NULL,
    image_name VARCHAR(200) NOT NULL,
    object_key VARCHAR(512) NOT NULL,
    sha256 CHAR(64) NOT NULL,
    file_size BIGINT NOT NULL,
    width INT NOT NULL,
    height INT NOT NULL,
    state VARCHAR(16) NOT NULL DEFAULT 'pending',
    realistic TINYINT NULL,
    relevant TINYINT NULL,
    note VARCHAR(300) NOT NULL DEFAULT '',
    sample_id BIGINT NULL,
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    reviewed_by VARCHAR(128) NULL,
    reviewed_at DATETIME NULL,
    INDEX idx_review_list (tenant_id, dataset_id, state, created_at),
    INDEX idx_review_content (tenant_id, dataset_id, sha256)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
