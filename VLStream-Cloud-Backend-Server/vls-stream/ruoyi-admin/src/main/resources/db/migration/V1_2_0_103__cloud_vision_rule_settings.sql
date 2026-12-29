-- Old polling intervals are obsolete. Zero is adaptive and mandatory for video.
ALTER TABLE vls_cloud_vision_rule
    ADD COLUMN target_interval_ms int NOT NULL DEFAULT 0,
    ADD COLUMN confidence_percent int NOT NULL DEFAULT 80;
