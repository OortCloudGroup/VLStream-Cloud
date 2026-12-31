package com.ruoyi.vlstream.test.vlstream.cloudai;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.ruoyi.common.exception.ServiceException;
import com.ruoyi.vlstream.test.vlstream.pojo.entity.LlmProvider;
import com.ruoyi.vlstream.test.vlstream.service.LlmReviewManagementService;
import com.ruoyi.vlstream.test.vlstream.service.ModelArtifactObjectStore;
import com.ruoyi.vlstream.test.vlstream.service.OpenAiVisionClient;
import com.ruoyi.vlstream.test.vlstream.service.VisionCapabilities;
import lombok.RequiredArgsConstructor;
import org.apache.commons.lang3.StringUtils;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.util.*;

@Service
@RequiredArgsConstructor
public class CloudVisionRules {
    private final CloudDeviceService devices;
    private final CloudAiSources sources;
    private final LlmReviewManagementService providers;
    private final JdbcTemplate jdbc;


    public static class Input {
        public List<String> cameras;
        public Long providerId;
        public String prompt;
        public Integer targetIntervalMs;
        public Integer confidencePercent;
        // Accepted from older consoles, never used to schedule capture or select the prompt.
        @Deprecated public boolean changeOnly;
        @Deprecated public int seconds;
        public String origin;
        public Boolean enabled;
        public int revision;
    }

    public List<Map<String,Object>> list() {
        return list(false, null, null);
    }

    List<Map<String,Object>> list(boolean flows, String protocol, String rowId) {
        CloudDataScope access = CloudDataScope.current(devices.executionScope());
        List<Map<String,Object>> rows = jdbc.queryForList("SELECT id, camera_json, CAST(provider_id AS CHAR) AS providerId, "
            + "model_name AS modelName, prompt, input_mode AS inputMode, delay_seconds AS delaySeconds, missed_windows AS missedWindows, origin, enabled, "
            + "target_interval_ms AS targetIntervalMs, confidence_percent AS confidencePercent, "
            + "revision, state, message, last_check AS lastCheck, CAST(last_event_id AS CHAR) AS eventId, lease_until "
            + "FROM vls_cloud_vision_rule WHERE " + access.where()
            + (flows ? " AND origin='FLOW' AND protocol=? AND device_row_id=?" : " AND origin<>'FLOW'")
            + " AND deleted_at=0 ORDER BY create_time DESC,id",
            flows ? access.args(protocol, Long.parseLong(rowId)) : access.args());
        for (Map<String,Object> row : rows) {
            JsonNode camera = devices.read(row.remove("camera_json").toString());
            Map<String,String> safe = new HashMap<>();
            for (String field : Arrays.asList("name","protocol","deviceRowId","deviceId","streamId"))
                safe.put(field, camera.path(field).asText(""));
            row.put("camera", safe);
            if (flows) row.put("rule", camera.path("flow"));
            else restoreCondition(row, camera);
            row.put("enabled", flag(row.get("enabled")));
            if (row.get("inputMode") == null && "-1".equals(String.valueOf(row.get("providerId")))) row.put("inputMode", "VIDEO");
            long lease = ((Number) row.remove("lease_until")).longValue();
            if (flag(row.get("enabled")) && row.get("lastCheck") instanceof Number && lease > System.currentTimeMillis()) {
                // A longer collection window by itself is not inference latency.
                long behind = (System.currentTimeMillis() - ((Number)row.get("lastCheck")).longValue()
                    - VisionCadence.MAX_INTERVAL_MS) / 1000;
                row.put("delaySeconds", Math.max(behind, ((Number) row.get("delaySeconds")).longValue()));
            }
            if (!flag(row.get("enabled"))) row.put("state", lease > System.currentTimeMillis() ? "STOPPING" : "DISABLED");
            else if (lease <= System.currentTimeMillis() && !CloudCameraPresence.OFFLINE.equals(row.get("state")) && !"ERROR".equals(row.get("state"))) row.put("state", "QUEUED");
        }
        return rows;
    }

    static boolean flag(Object value) { return Boolean.TRUE.equals(value) || "1".equals(String.valueOf(value)); }

    // Standalone rules predate flows. Keep the old bounded column for list clients,
    // and retain the full condition in the same versioned snapshot used by the worker.
    private static String snapshot(JsonNode camera, String prompt) {
        ObjectNode copy = camera.deepCopy();
        copy.remove("visionCondition");
        if (prompt.length() > 400) copy.put("visionCondition", prompt);
        return copy.toString();
    }

    private static String summary(String prompt) {
        if (prompt.length() <= 400) return prompt;
        return prompt.substring(0, Character.isHighSurrogate(prompt.charAt(398)) ? 398 : 399) + "…";
    }

    static void restoreCondition(Map<String,Object> row, JsonNode camera) {
        if (camera.path("visionCondition").isTextual()) row.put("prompt", camera.path("visionCondition").asText());
    }

    private LlmProvider validate(Input input) {
        if (input.enabled == null || input.providerId == null || StringUtils.isBlank(input.prompt)
                || input.prompt.length() > OpenAiVisionClient.MAX_CONDITION_LENGTH)
            throw new ServiceException("请选择视觉模型并填写告警条件");
        input.prompt = input.prompt.trim();
        LlmProvider provider = providers.requireVisual(input.providerId);
        if (input.confidencePercent != null && (input.confidencePercent < 1 || input.confidencePercent > 100))
            throw new ServiceException("告警置信度须为 1% 至 100%");
        if ("VIDEO".equals(VisionCapabilities.mode(provider))) {
            // Switching away from frames must never carry over a manual image cadence.
            input.targetIntervalMs = 0;
        } else if (input.targetIntervalMs != null && !VisionCadence.validTarget(input.targetIntervalMs)) {
            throw new ServiceException("连续多帧的送检间隔须为 1 至 7 秒");
        }
        return provider;
    }

    static String fingerprint(JsonNode camera, Input input) {
        return fingerprint(camera, input, false);
    }

    private static String fingerprint(JsonNode camera, Input input, boolean legacyChangeOnly) {
        return ModelArtifactObjectStore.hash(camera.path("protocol").asText() + ":" + camera.path("deviceRowId").asText()
            + ":" + camera.path("streamId").asText("") + ":" + legacyChangeOnly + ":" + input.prompt);
    }

    @Transactional(rollbackFor = Exception.class)
    public List<String> create(Input input) {
        if (input.cameras == null || input.cameras.isEmpty() || input.cameras.size() > 20)
            throw new ServiceException("请选择 1 至 20 台摄像机");
        String tenant = CloudAiService.tenant(), actor = CloudAiService.actor(), scope = devices.executionScope();
        LlmProvider provider = validate(input);
        List<String> ids = new ArrayList<>();
        devices.lockOwner(tenant, actor, scope);
        for (String grant : input.cameras) {
            JsonNode camera = sources.owned(grant);
            String fingerprint = uniqueKey(CloudDataScope.current(scope), camera, input, "");
            String protocol = camera.path("protocol").asText(), row = camera.path("deviceRowId").asText();
            devices.includeCamera(tenant, actor, scope, protocol, row);
            String id = UUID.randomUUID().toString();
            jdbc.update("INSERT INTO vls_cloud_vision_rule(id,tenant_id,actor_id,scope,protocol,device_row_id,camera_json,"
                + "fingerprint,provider_id,model_name,prompt,change_only,interval_seconds,origin,enabled,state,input_mode,"
                + "target_interval_ms,confidence_percent) VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)", id, tenant, actor, scope, protocol, Long.parseLong(row),
                snapshot(camera, input.prompt), fingerprint, input.providerId, provider.getModelName(), summary(input.prompt), false,
                0, "SQUARE".equals(input.origin) ? "SQUARE" : "CLOUD", input.enabled, input.enabled ? "QUEUED" : "DISABLED", VisionCapabilities.mode(provider),
                input.targetIntervalMs == null ? 0 : input.targetIntervalMs,
                input.confidencePercent == null ? 80 : input.confidencePercent);
            ids.add(id);
        }
        return ids;
    }

    private String uniqueKey(CloudDataScope access, JsonNode camera, Input input, String exclude) {
        // Old rules included the removed state/change option in the uniqueness key.
        String key = fingerprint(camera, input);
        if (!jdbc.queryForList("SELECT id FROM vls_cloud_vision_rule WHERE " + access.where() + " AND deleted_at=0 AND fingerprint IN (?,?) AND id<>? FOR UPDATE",
                access.args(key, fingerprint(camera, input, true), exclude)).isEmpty())
            throw new ServiceException("这路视频已有相同条件，请在摄像机配置中修改或启用", 409);
        return key;
    }

    @Transactional(rollbackFor = Exception.class)
    public void change(String id, Input input) {
        String tenant = CloudAiService.tenant(), actor = CloudAiService.actor(), scope = devices.executionScope();
        devices.lockOwner(tenant, actor, scope);
        CloudDataScope access = CloudDataScope.current(scope);
        List<Map<String,Object>> found = jdbc.queryForList("SELECT * FROM vls_cloud_vision_rule WHERE " + access.where()
            + " AND origin<>'FLOW' AND deleted_at=0 AND id=? AND revision=? FOR UPDATE", access.args(id, input.revision));
        if (found.size() != 1 || input.enabled == null) throw new ServiceException("配置已变更，请刷新后操作", 409);
        Map<String,Object> row = found.get(0);
        JsonNode camera = devices.read(row.get("camera_json").toString());
        restoreCondition(row, camera);
        // Stopping never depends on the provider or a working camera.
        if (input.prompt != null || input.enabled) {
            if (input.prompt == null) {
                input.providerId = ((Number)row.get("provider_id")).longValue();
                input.prompt = row.get("prompt").toString();
                input.targetIntervalMs = null;
                input.confidencePercent = null;
            }
            LlmProvider provider = validate(input);
            String key = uniqueKey(access, camera, input, id);
            jdbc.update("UPDATE vls_cloud_vision_rule SET fingerprint=?,provider_id=?,model_name=?,prompt=?,camera_json=?,"
                + "change_only=0,interval_seconds=0,input_mode=?,target_interval_ms=COALESCE(?,target_interval_ms),"
                + "confidence_percent=COALESCE(?,confidence_percent) WHERE id=?",
                key, input.providerId, provider.getModelName(), summary(input.prompt), snapshot(camera, input.prompt), VisionCapabilities.mode(provider),
                input.targetIntervalMs, input.confidencePercent, id);
        }
        if (input.enabled) devices.includeCamera(tenant, actor, scope, camera.path("protocol").asText(), camera.path("deviceRowId").asText());
        // Changing only delivery settings on a live rule must not alert twice for the same incident.
        boolean keepMatch = input.enabled && flag(row.get("enabled")) && flag(row.get("matched"))
            && Objects.equals(input.prompt, row.get("prompt"));
        jdbc.update("UPDATE vls_cloud_vision_rule SET enabled=?,revision=revision+1,matched=?,retry_at=0,state=?,message=NULL,delay_seconds=0,missed_windows=0,last_check=NULL WHERE id=?",
            input.enabled, keepMatch, input.enabled ? "QUEUED" : "DISABLED", id);
    }

    @Transactional(rollbackFor = Exception.class)
    public void delete(String id, int revision) {
        String tenant = CloudAiService.tenant(), actor = CloudAiService.actor(), scope = devices.executionScope();
        devices.lockOwner(tenant, actor, scope);
        CloudDataScope access = CloudDataScope.current(scope);
        List<Map<String,Object>> found = jdbc.queryForList("SELECT id,fingerprint,revision FROM vls_cloud_vision_rule WHERE " + access.where()
            + " AND origin<>'FLOW' AND deleted_at=0 AND id=? FOR UPDATE", access.args(id));
        if (found.size() != 1) throw new ServiceException("配置不存在或无权操作", 403);
        Map<String,Object> row = found.get(0);
        if (((Number)row.get("revision")).intValue() != revision) throw new ServiceException("配置已变更，请刷新后操作", 409);
        Long previous = jdbc.queryForObject("SELECT COALESCE(MAX(deleted_at),0) FROM vls_cloud_vision_rule WHERE " + access.where()
            + " AND fingerprint=?", Long.class, access.args(row.get("fingerprint")));
        long deletedAt = Math.max(System.currentTimeMillis(), (previous == null ? 0L : previous) + 1L);
        jdbc.update("UPDATE vls_cloud_vision_rule SET deleted_at=?,enabled=0,revision=revision+1,matched=0,retry_at=0,"
            + "state='DISABLED',message=NULL,delay_seconds=0,missed_windows=0 WHERE id=?", deletedAt, id);
    }
}
