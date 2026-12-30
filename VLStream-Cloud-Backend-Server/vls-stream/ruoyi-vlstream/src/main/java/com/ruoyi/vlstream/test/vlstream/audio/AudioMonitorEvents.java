package com.ruoyi.vlstream.test.vlstream.audio;

import cn.hutool.core.util.IdUtil;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.ruoyi.common.exception.ServiceException;
import com.ruoyi.vlstream.test.vlstream.cloudai.CloudAiLocalEventSink;
import com.ruoyi.vlstream.test.vlstream.cloudai.CloudAiService;
import com.ruoyi.vlstream.test.vlstream.cloudai.CloudDataScope;
import com.ruoyi.vlstream.test.vlstream.compute.ComputeSharedQueueService;
import com.ruoyi.vlstream.test.vlstream.cloudai.CloudDeviceEvents;
import com.ruoyi.vlstream.test.vlstream.pojo.dto.ActiveSafetyEventReport;
import com.ruoyi.vlstream.test.vlstream.pojo.entity.DeviceInfo;
import com.ruoyi.vlstream.test.vlstream.pojo.entity.EventManagement;
import com.ruoyi.vlstream.test.vlstream.service.CloudAiEvidenceStore;
import com.ruoyi.vlstream.test.vlstream.service.DeviceMediaUploadService;
import com.ruoyi.vlstream.test.vlstream.service.VlsEventReportApplicationService;
import lombok.RequiredArgsConstructor;
import org.apache.commons.lang3.StringUtils;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Service
@RequiredArgsConstructor
public class AudioMonitorEvents {
    private final JdbcTemplate jdbc;
    private final ObjectMapper json;
    private final CloudAiEvidenceStore evidence;
    private final DeviceMediaUploadService media;
    private final CloudAiLocalEventSink local;
    private final VlsEventReportApplicationService application;
    private final ComputeSharedQueueService queue;

    @Transactional(rollbackFor = Exception.class)
    public long ingest(Map<String, Object> rule, String triggerSource, JsonNode alert, Path clipPath) throws IOException {
        String tenant = CloudAiService.tenant();
        String ruleId = (String) rule.get("id");
        String id = alert.path("eventId").asText("");
        boolean simulation = "SIMULATION".equals(triggerSource);
        if (!tenant.equals(rule.get("tenant_id")) || !id.matches("[a-f0-9]{8}(-[a-f0-9]{4}){3}-[a-f0-9]{12}")
                || !(simulation || "STREAM".equals(triggerSource))
                || (!simulation && !"CAMERA".equals(rule.get("source_mode")))) {
            throw new ServiceException("音频事件身份无效", 403);
        }
        List<Map<String, Object>> locked = jdbc.queryForList("SELECT id FROM vls_audio_monitor_rule WHERE id=?"
            + " AND tenant_id=? AND actor_id=? AND scope=? AND revision=? AND is_deleted=0"
            + (simulation ? "" : " AND enabled=1 AND source_mode='CAMERA'") + " FOR UPDATE",
            ruleId, tenant, rule.get("actor_id"), rule.get("scope"), rule.get("revision"));
        if (locked.isEmpty()) throw new ServiceException("音频规则已变更，请重新加载");
        String sink = application.isMultiTenant() ? "VLS" : "LOCAL";
        List<Map<String, Object>> existing = jdbc.queryForList("SELECT tenant_id,rule_id,event_id,event_sink FROM vls_audio_monitor_event WHERE id=? FOR UPDATE", id);
        if (!existing.isEmpty()) {
            Map<String, Object> row = existing.get(0);
            if (!tenant.equals(row.get("tenant_id")) || !ruleId.equals(row.get("rule_id")) || !sink.equals(row.get("event_sink"))) {
                throw new ServiceException("重复音频事件身份不一致");
            }
            return ((Number) row.get("event_id")).longValue();
        }
        long detected = alert.path("detectedAt").asLong();
        String label = alert.path("matchedLabel").asText("");
        Double score = alert.hasNonNull("confidence") ? alert.path("confidence").asDouble(-1) : null;
        JsonNode matches = alert.path("matches");
        if (detected <= 0 || detected > System.currentTimeMillis() + 60000 || StringUtils.isBlank(label) || label.length() > 120
                || !matches.isArray() || !label.equals(matches.path(0).path("label").asText()) || matches.size() > 512
                || (score != null && !(score >= 0 && score <= 1)) || alert.path("clipDurationMs").asInt() <= 0) {
            throw new ServiceException("音频事件的检测结果无效");
        }
        JsonNode camera = json.readTree(String.valueOf(rule.get("camera_json")));
        DeviceInfo device = new DeviceInfo();
        device.setTenantId(tenant);
        device.setDeviceId(simulation ? "sim:" + ruleId : CloudDeviceEvents.eventDeviceId(camera));
        device.setDeviceName(simulation ? "模拟音频" : StringUtils.left(camera.path("name").asText(device.getDeviceId()), 120));
        device.setAddress(simulation ? "" : camera.path("address").asText(""));
        String mediaId = evidence.archiveAudio(clipPath, ruleId, id, device.getDeviceId(),
            alert.path("clipSize").asLong(), alert.path("clipSha256").asText());
        ObjectNode data = json.createObjectNode().put("source", "AUDIO_MONITOR").put("audio_monitor_event_id", id)
            .put("ruleId", ruleId).put("ruleName", String.valueOf(rule.get("name"))).put("matchedLabel", label)
            .put("confidence", score).put("triggerSource", triggerSource).put("modelId", String.valueOf(rule.get("model_id")))
            .put("taskType", String.valueOf(rule.get("task_type"))).put("detectedAt", detected)
            .put("actualPreSeconds", alert.path("actualPreSeconds").asDouble())
            .put("actualPostSeconds", alert.path("actualPostSeconds").asDouble());
        data.set("matches", matches);
        JsonNode model = json.readTree(String.valueOf(rule.get("model_json")));
        if (model.hasNonNull("modelName")) data.set("modelName", model.get("modelName"));
        ObjectNode reference = data.putObject("cameraReference");
        if (!simulation) {
            for (String field : Arrays.asList("protocol", "deviceRowId", "deviceId", "streamId", "channelId", "channelName")) {
                if (camera.hasNonNull(field)) reference.set(field, camera.get(field));
            }
        }
        long eventId = IdUtil.getSnowflakeNextId();
        String message = "audio-monitor:" + id;
        String description = rule.get("name") + " · " + label;
        List<String> audio = Collections.singletonList(mediaId);
        if (application.isMultiTenant()) {
            EventManagement event = new EventManagement();
            event.setId(eventId);
            event.setMqttMessageId(message);
            event.setDeviceEventId(id);
            event.setMediaId(mediaId);
            event.setEventType(StringUtils.left(label, 80));
            event.setEventDesc(description);
            event.setReportDevice(device.getDeviceId());
            event.setReportLocation(device.getAddress());
            event.setReportTime(new Date(detected));
            event.setEventData(data.toString());
            application.persistAudioMonitorEvent(event, device, audio);
        } else {
            local.create(tenant, eventId, ActiveSafetyEventReport.builder().sourceMessageId(message).deviceEventId(id)
                .deviceId(device.getDeviceId()).deviceName(device.getDeviceName()).address(device.getAddress())
                .eventType(label).description(description).eventTime(new Date(detected)).mediaId(mediaId)
                .imageMediaIds(Collections.emptyList()).videoMediaIds(Collections.emptyList()).audioMediaIds(audio)
                .mqttPayloadJson(data.toString()).build());
        }
        jdbc.update("INSERT INTO vls_audio_monitor_event(id,tenant_id,rule_id,event_id,event_sink,trigger_source,device_id,"
            + "device_name,model_id,task_type,matched_label,confidence,detected_at,audio_media_id,audio_duration_ms,detail_json)"
            + " VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)", id, tenant, ruleId, eventId, sink, triggerSource, device.getDeviceId(),
            device.getDeviceName(), rule.get("model_id"), rule.get("task_type"), label, score, detected, mediaId,
            alert.path("clipDurationMs").asInt(), data.toString());
        return eventId;
    }

    private CloudDataScope access() {
        return CloudDataScope.current(AudioMonitorService.executionScope(queue, application));
    }

    private String from(CloudDataScope access) {
        String base = " FROM vls_audio_monitor_event a JOIN vls_audio_monitor_rule r ON r.id=a.rule_id AND r.tenant_id=a.tenant_id ";
        String join = application.isMultiTenant()
            ? "JOIN vls_event_management e ON e.id=a.event_id AND e.tenant_id COLLATE utf8mb4_general_ci=a.tenant_id AND e.is_deleted=0 AND a.event_sink='VLS' "
            : "JOIN oort_task_event e ON e.id=CAST(a.event_id AS CHAR) COLLATE utf8mb4_general_ci AND e.no=0 "
                + "AND e.tenant_id COLLATE utf8mb4_general_ci=a.tenant_id AND e.deleted_at=0 AND a.event_sink='LOCAL' ";
        return base + join + "WHERE " + access.where("r.");
    }

    private String select() {
        String status = application.isMultiTenant() ? "e.event_status" : "IF(e.status=1,'completed','processing')";
        return "SELECT a.id,a.id AS audioMonitorEventId,CAST(a.event_id AS CHAR) AS eventId,a.rule_id AS ruleId,"
            + "a.trigger_source AS triggerSource,a.device_id AS deviceId,a.device_name AS deviceName,"
            + "CAST(a.model_id AS CHAR) AS modelId,a.task_type AS taskType,a.matched_label AS matchedLabel,"
            + "a.confidence,a.detected_at AS detectedAt,a.audio_media_id AS audioMediaId,a.audio_duration_ms AS audioDurationMs,"
            + "a.detail_json," + status + " AS eventStatus";
    }

    public Map<String, Object> page(int page, int size, String search, String ruleId) {
        CloudDataScope access = access();
        List<Object> args = new ArrayList<>(Arrays.asList(access.args()));
        String query = from(access);
        if (StringUtils.isNotBlank(ruleId)) {
            query += " AND a.rule_id=?";
            args.add(ruleId);
        }
        if (StringUtils.isNotBlank(search)) {
            query += " AND (r.name LIKE ? OR a.device_name LIKE ? OR a.matched_label LIKE ?)";
            args.addAll(Collections.nCopies(3, "%" + search.trim() + "%"));
        }
        Long total = jdbc.queryForObject("SELECT COUNT(*)" + query, Long.class, args.toArray());
        int limit = Math.max(1, Math.min(size, 100));
        args.add(limit);
        args.add((Math.max(page, 1) - 1L) * limit);
        List<Map<String, Object>> records = jdbc.queryForList(select() + query + " ORDER BY a.detected_at DESC,a.id DESC LIMIT ? OFFSET ?", args.toArray());
        records.forEach(this::decorate);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("records", records);
        result.put("total", total);
        return result;
    }

    public Map<String, Object> detail(String eventId) {
        boolean formal = eventId.matches("[0-9]{1,19}");
        CloudDataScope access = access();
        List<Map<String, Object>> rows = jdbc.queryForList(select() + from(access) + (formal ? " AND a.event_id=?" : " AND a.id=?"),
            access.args(eventId));
        if (rows.isEmpty()) throw new ServiceException("音频事件不存在或无权访问", 403);
        return decorate(rows.get(0));
    }

    private Map<String, Object> decorate(Map<String, Object> row) {
        try {
            row.put("detail", json.readTree(String.valueOf(row.remove("detail_json"))));
        } catch (IOException failure) {
            throw new ServiceException("音频事件详情格式错误");
        }
        String mediaId = (String) row.get("audioMediaId");
        try {
            row.put("audioUrl", mediaId == null ? null : media.getPrivateViewUrl(mediaId, 300));
        } catch (RuntimeException unavailable) {
            row.put("audioUrl", null);
        }
        return row;
    }
}
