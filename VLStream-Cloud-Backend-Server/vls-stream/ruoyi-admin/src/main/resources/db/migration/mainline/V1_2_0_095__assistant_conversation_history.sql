CREATE TABLE vls_assistant_conversation (
    id CHAR(36) NOT NULL,
    tenant_id VARCHAR(64) NOT NULL,
    owner_hash CHAR(64) NOT NULL COMMENT '模式、用户及已核实的平台身份',
    grant_hash CHAR(64) NOT NULL COMMENT '部门、角色与权限范围',
    source_json TEXT NULL COMMENT '视频目录和协议来源标识，不含画面或播放地址',
    title VARCHAR(120) NOT NULL,
    updated_at BIGINT NOT NULL,
    deleted TINYINT NOT NULL DEFAULT 0 COMMENT '删除后仅保留空标记，阻止迟到写入',
    PRIMARY KEY (id),
    KEY ix_assistant_owner (tenant_id, owner_hash, grant_hash, deleted, updated_at, id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin COMMENT='VLS 助手个人对话';

CREATE TABLE vls_assistant_message (
    id BIGINT NOT NULL AUTO_INCREMENT,
    conversation_id CHAR(36) NOT NULL,
    request_id CHAR(36) NOT NULL,
    question TEXT NULL,
    answer MEDIUMTEXT NOT NULL,
    event_id VARCHAR(80) NULL,
    created_at BIGINT NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_assistant_request (conversation_id, request_id),
    KEY ix_assistant_message (conversation_id, id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin COMMENT='VLS 助手历史文本与告警关联';
