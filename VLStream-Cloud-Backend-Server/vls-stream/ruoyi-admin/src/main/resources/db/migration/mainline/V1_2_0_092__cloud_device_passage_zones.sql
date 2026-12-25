-- Existing crossings and their observation minutes belong to the line (NULL zone).
ALTER TABLE vls_cloud_device_passage
    ADD COLUMN zone_id VARCHAR(36) CHARACTER SET ascii COLLATE ascii_bin NULL,
    ADD COLUMN zone_name VARCHAR(32) COLLATE utf8mb4_bin NULL;
