package com.ruoyi.vlstream.test.vlstream.cloudai;

import com.fasterxml.jackson.databind.JsonNode;
import com.ruoyi.common.exception.ServiceException;
import com.ruoyi.common.helper.TenantContextHolder;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import java.util.*;

/** Desired enablement belongs to the operator. Offline is a reversible runtime hold. */
@Slf4j
@Component
@RequiredArgsConstructor
public class CloudCameraPresence {
    static final String OFFLINE = "PAUSED_OFFLINE";
    static final String WAIT = "设备离线，已暂停，上线后自动恢复";
    private final JdbcTemplate jdbc;
    private final CloudDeviceService devices;
    private final CloudAiSources sources;
    private final TransactionTemplate transactions;
    private final ExecutionScopeWatch scopeWatch = new ExecutionScopeWatch("Camera presence", 60000);

    static boolean offlineError(Throwable error) {
        return error instanceof ServiceException && error.getMessage() != null
            && (error.getMessage().contains("设备离线") || error.getMessage().contains("设备已离线")
                || error.getMessage().contains("ISUP 设备未注册"));
    }

    static Boolean online(JsonNode source) {
        if (source.path("online").isBoolean()) return source.get("online").asBoolean();
        String state = source.path("state").asText();
        if ("ONLINE".equals(state)) return true;
        if ("OFFLINE".equals(state)) return false;
        if ("ISUP".equals(source.path("protocol").asText()) && source.hasNonNull("streamId")) return true;
        return null;
    }

    @Scheduled(fixedDelay = 10000, initialDelay = 3000)
    public void synchronize() {
        String scope = scopeWatch.scope(devices::executionScope);
        if (scope == null) return;
        Map<String,Boolean> states = new HashMap<>();
        String previous = TenantContextHolder.getTenantId();
        try {
            scan("vision", "SELECT id,tenant_id,actor_id,revision,camera_json,state FROM vls_cloud_vision_rule"
                + " WHERE scope=? AND enabled=1 AND deleted_at=0 AND origin='FLOW'", scope, states);
            scan("gpu", "SELECT id,tenant_id,actor_id,revision,camera_json,group_id FROM vls_cloud_device_binding"
                + " WHERE scope=? AND enabled=1 AND deleted_at=0 AND algorithm_id LIKE 'flow:%'", scope, states);
            scan("audio", "SELECT id,tenant_id,actor_id,revision,camera_json,runtime_state AS state FROM vls_audio_monitor_rule"
                + " WHERE scope=? AND enabled=1 AND is_deleted=0 AND source_mode='CAMERA' AND runtime_state<>'NO_AUDIO_TRACK'", scope, states);
        } finally {
            if (previous == null) TenantContextHolder.clear(); else TenantContextHolder.setTenantId(previous);
        }
    }

    private void scan(String kind, String sql, String scope, Map<String,Boolean> states) {
        for (Map<String,Object> row : jdbc.queryForList(sql, scope)) {
            String tenant = (String)row.get("tenant_id"), actor = (String)row.get("actor_id");
            TenantContextHolder.setTenantId(tenant);
            try {
                JsonNode camera = devices.read((String)row.get("camera_json"));
                String grant = camera.path("grantId").asText();
                if (grant.isEmpty()) continue;
                String owner = CloudAiSources.grantOwner(camera, actor);
                String key = Arrays.asList(tenant, owner, grant).toString();
                if (!states.containsKey(key)) {
                    try {
                        // No run ID: validate the stored grant, do not acquire a stream.
                        states.put(key, online(sources.resolve(grant, tenant, owner)));
                    } catch (RuntimeException e) {
                        states.put(key, offlineError(e) ? Boolean.FALSE : null);
                    }
                }
                Boolean online = states.get(key);
                boolean paused = "gpu".equals(kind) ? camera.path("_offline").asBoolean() : OFFLINE.equals(row.get("state"));
                if (online == null || paused != online.booleanValue()) continue;
                transactions.executeWithoutResult(tx -> update(kind, scope, row, !online));
            } catch (RuntimeException unavailable) {
                log.warn("Camera state sync skipped for {} ({})", row.get("id"), unavailable.getClass().getSimpleName());
            }
        }
    }

    void update(String kind, String scope, Map<String,Object> row, boolean pause) {
        String tenant = (String)row.get("tenant_id"), actor = (String)row.get("actor_id");
        String where = " WHERE id=? AND tenant_id=? AND scope=? AND revision=? AND enabled=1";
        String next = pause ? OFFLINE : "QUEUED", message = pause ? WAIT : null;
        String old = pause ? "<>'PAUSED_OFFLINE'" : "='PAUSED_OFFLINE'";
        Object id = row.get("id"), revision = row.get("revision");
        if ("vision".equals(kind)) {
            jdbc.update("UPDATE vls_cloud_vision_rule SET state=?,message=?,retry_at=0,lease_key=NULL,lease_until=0"
                + where + " AND deleted_at=0 AND state" + old, next, message, id, tenant, scope, revision);
        } else if ("audio".equals(kind)) {
            jdbc.update("UPDATE vls_audio_monitor_rule SET runtime_state=?,runtime_message=?,last_heartbeat_at=NULL"
                + where + " AND is_deleted=0 AND runtime_state<>'NO_AUDIO_TRACK' AND runtime_state" + old,
                next, message, id, tenant, scope, revision);
        } else {
            devices.lockOwner(tenant, actor, scope);
            String group = (String)row.get("group_id");
            String expr = pause ? "JSON_SET(camera_json,'$._offline',CAST('true' AS JSON))"
                : "JSON_REMOVE(camera_json,'$._offline')";
            if (jdbc.update("UPDATE vls_cloud_device_binding SET camera_json=" + expr + where
                    + " AND deleted_at=0 AND group_id=? AND camera_json=?", id, tenant, scope, revision, group, row.get("camera_json")) == 1)
                devices.changed(group);
        }
    }
}
