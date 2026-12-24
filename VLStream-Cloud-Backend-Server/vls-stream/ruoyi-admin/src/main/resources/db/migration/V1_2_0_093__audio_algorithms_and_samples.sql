SET @audio_ddl = IF(EXISTS(SELECT 1 FROM information_schema.columns
    WHERE table_schema = DATABASE() AND table_name = 'vls_annotation_image' AND column_name = 'media_duration_ms'),
    'SELECT 1', 'ALTER TABLE vls_annotation_image ADD COLUMN media_duration_ms BIGINT NULL COMMENT ''音频/视频时长（毫秒）''');
PREPARE audio_stmt FROM @audio_ddl;
EXECUTE audio_stmt;
DEALLOCATE PREPARE audio_stmt;

SET @audio_ddl = IF(EXISTS(SELECT 1 FROM information_schema.columns
    WHERE table_schema = DATABASE() AND table_name = 'vls_annotation_image' AND column_name = 'audio_sample_rate'),
    'SELECT 1', 'ALTER TABLE vls_annotation_image ADD COLUMN audio_sample_rate INT NULL COMMENT ''音频采样率(Hz)''');
PREPARE audio_stmt FROM @audio_ddl;
EXECUTE audio_stmt;
DEALLOCATE PREPARE audio_stmt;

SET @audio_ddl = IF(EXISTS(SELECT 1 FROM information_schema.columns
    WHERE table_schema = DATABASE() AND table_name = 'vls_annotation_image' AND column_name = 'audio_channels'),
    'SELECT 1', 'ALTER TABLE vls_annotation_image ADD COLUMN audio_channels TINYINT NULL COMMENT ''音频声道数''');
PREPARE audio_stmt FROM @audio_ddl;
EXECUTE audio_stmt;
DEALLOCATE PREPARE audio_stmt;

INSERT INTO vls_algorithm_repository
    (tenant_id, name, parent_id, sort_order, algorithm_count, repository_type, remark,
     status, is_deleted, create_user, create_dept, create_time, update_time)
SELECT '000000', '智能语音', 0, 100, 0, 'basic', '覆盖语音识别、语音合成、声音分类、声纹识别、语音唤醒与语音翻译等智能语音算法',
       1, 0, NULL, NULL, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP
WHERE NOT EXISTS (SELECT 1 FROM vls_algorithm_repository WHERE tenant_id = '000000' AND name = '智能语音' AND is_deleted = 0);

SET @audio_repo = (SELECT MIN(id) FROM vls_algorithm_repository WHERE tenant_id = '000000'
    AND name = '智能语音' AND is_deleted = 0 AND repository_type = 'basic' AND create_user IS NULL);
UPDATE vls_algorithm_repository SET shared_catalog_id = id WHERE id = @audio_repo;

INSERT INTO vls_algorithm (tenant_id, repository_id, name, category, description, input_format, output_format,
    is_system, catalog_seed, gpu_required, status, is_deleted, create_user, create_dept, image_url, create_time, update_time)
SELECT '000000', @audio_repo, seed.name, seed.category, seed.description, seed.input_format, seed.output_format,
       1, 1, 0, 1, 0, NULL, NULL, NULL, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP
FROM (
    SELECT '通用语音识别' AS name, 'speechRecognition' AS category, '将录音中的语音转写为文字' AS description, 'audio' AS input_format, 'text' AS output_format
    UNION ALL SELECT '自然语音合成', 'speechSynthesis', '将输入文本合成为语音', 'text', 'audio'
    UNION ALL SELECT '环境声音分类', 'soundClassification', '识别环境中的声音类别', 'audio', 'label'
    UNION ALL SELECT '声纹身份识别', 'voiceprintRecognition', '根据声纹特征区分说话人', 'audio', 'label'
    UNION ALL SELECT '关键词语音唤醒', 'speechWakeup', '检测语音中是否出现指定唤醒词', 'audio', 'event'
    UNION ALL SELECT '实时语音翻译', 'speechTranslation', '将语音翻译为目标语言文本', 'audio', 'text'
) seed
WHERE @audio_repo IS NOT NULL AND NOT EXISTS (SELECT 1 FROM vls_algorithm existing
    WHERE existing.repository_id = @audio_repo AND existing.tenant_id = '000000' AND existing.name = seed.name AND existing.is_deleted = 0);

UPDATE vls_algorithm_repository SET algorithm_count = (SELECT COUNT(*) FROM vls_algorithm
    WHERE repository_id = @audio_repo AND is_deleted = 0) WHERE id = @audio_repo;
