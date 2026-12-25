ALTER TABLE vls_dataset_import_job
    ADD COLUMN retry_revision INT NOT NULL DEFAULT 0;
