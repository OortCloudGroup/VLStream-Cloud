-- A private list of WVP references. Membership never grants access to a device or starts a stream.
CREATE TABLE IF NOT EXISTS vls_cloud_managed_camera (
    tenant_id varchar(64) COLLATE utf8mb4_bin NOT NULL,
    actor_id varchar(128) COLLATE utf8mb4_bin NOT NULL,
    scope varchar(72) COLLATE utf8mb4_bin NOT NULL,
    protocol varchar(16) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    device_row_id bigint NOT NULL,
    added_at datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    PRIMARY KEY (tenant_id, actor_id, scope, protocol, device_row_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

-- Include disabled bindings once. Later removals must survive page loads and service restarts.
INSERT IGNORE INTO vls_cloud_managed_camera (tenant_id, actor_id, scope, protocol, device_row_id, added_at)
SELECT tenant_id, actor_id, scope, protocol, row_id, MIN(create_time)
FROM (
    SELECT tenant_id, actor_id, scope, create_time,
           JSON_UNQUOTE(JSON_EXTRACT(camera_json, '$.protocol')) AS protocol,
           JSON_UNQUOTE(JSON_EXTRACT(camera_json, '$.deviceRowId')) AS row_id
    FROM vls_cloud_device_binding WHERE JSON_VALID(camera_json)
) cameras
WHERE protocol IN ('VLSTREAM','ONVIF','RTSP','CUSTOM','GB28181','ISUP','EHOME','DAHUA')
  AND row_id REGEXP '^[1-9][0-9]{0,18}$'
  AND (LENGTH(row_id) < 19 OR row_id <= '9223372036854775807')
GROUP BY tenant_id, actor_id, scope, protocol, row_id;
