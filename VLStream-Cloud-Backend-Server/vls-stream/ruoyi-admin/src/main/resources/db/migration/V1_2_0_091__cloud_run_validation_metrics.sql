-- Results belong to an execution, including when the same task is retrained.
ALTER TABLE vls_cloud_training_job
    ADD COLUMN validation_metrics JSON NULL,
    ADD INDEX idx_iteration_runs (tenant_id, dataset_id, job_state, update_time);
