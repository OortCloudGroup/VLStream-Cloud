package com.ruoyi.vlstream.test.vlstream.cloudai;

import cn.hutool.core.util.IdUtil;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.ruoyi.common.helper.TenantContextHolder;
import com.ruoyi.vlstream.test.vlstream.pojo.entity.DeviceInfo;
import com.ruoyi.vlstream.test.vlstream.pojo.entity.EventManagement;
import com.ruoyi.vlstream.test.vlstream.service.*;
import lombok.RequiredArgsConstructor;
import org.apache.commons.lang3.StringUtils;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.io.InputStream;
import java.math.BigDecimal;
import java.nio.file.*;
import java.util.*;

@Service
@RequiredArgsConstructor
public class CloudVisionEvents {
    private final JdbcTemplate jdbc;
    private final CloudAiEvidenceStore store;
    private final CloudAiReviewPublisher publisher;
    private final VlsEventReportApplicationService application;
    private final ObjectMapper json;

    static String outcome(OpenAiVisionClient.VisionDecision result, int thresholdPercent) {
        if (thresholdPercent < 1 || thresholdPercent > 100
                || result.getConfidence().compareTo(BigDecimal.valueOf(thresholdPercent, 2)) < 0) return "UNCERTAIN";
        return result.getDecision();
    }

    @Transactional(rollbackFor = Exception.class)
    public void accept(Map<String,Object> rule, String lease, JsonNode camera, VisionWindow window,
                       OpenAiVisionClient.VisionDecision result) throws Exception {
        String tenant = (String)rule.get("tenant_id"), ruleId = (String)rule.get("id");
        if (!tenant.equals(TenantContextHolder.getTenantId())) throw new IllegalStateException();
        List<Map<String,Object>> locked = jdbc.queryForList("SELECT matched FROM vls_cloud_vision_rule WHERE id=? AND tenant_id=? "
            + "AND actor_id=? AND scope=? AND enabled=1 AND deleted_at=0 AND revision=? AND lease_key=? AND lease_until>? FOR UPDATE",
            ruleId, tenant, rule.get("actor_id"), rule.get("scope"), rule.get("revision"), lease, System.currentTimeMillis());
        if (locked.isEmpty()) return;
        boolean matched = CloudVisionRules.flag(locked.get(0).get("matched"));
        String decision = outcome(result, ((Number) rule.getOrDefault("confidence_percent", 80)).intValue());
        if ("CONFIRMED".equals(decision) && VisualCondition.contradicts((String)rule.get("prompt"), result.getReason()))
            decision = "UNCERTAIN";
        Long eventId = null;
        if ("CONFIRMED".equals(decision) && !matched) {
            eventId = publish(rule, camera, window, result);
            matched = true;
        } else if ("REJECTED".equals(decision)) {
            matched = false;
        }
        long previousMisses = ((Number) rule.getOrDefault("missed_windows", 0)).longValue();
        jdbc.update("UPDATE vls_cloud_vision_rule SET matched=?,state=?,message=?,last_check=?,last_event_id=COALESCE(?,last_event_id),"
            + "delay_seconds=?,missed_windows=GREATEST(missed_windows,?) "
            + "WHERE id=? AND lease_key=?", matched, "UNCERTAIN".equals(decision) ? "UNCERTAIN" : "RUNNING",
            StringUtils.left(result.getReason(), 250), window.capturedAt(), eventId,
            Math.max(0L, (System.currentTimeMillis() - window.capturedAt()) / 1000L), previousMisses + window.missed(), ruleId, lease);
    }

    @Transactional(rollbackFor = Exception.class)
    public void acceptStep(Map<String,Object> rule, String lease, JsonNode camera, VisionWindow window,
                           JsonNode step, JsonNode trace) throws Exception {
        String tenant = (String) rule.get("tenant_id"), id = (String) rule.get("id");
        if (!tenant.equals(TenantContextHolder.getTenantId())) throw new IllegalStateException();
        if (jdbc.queryForList("SELECT id FROM vls_cloud_vision_rule WHERE id=? AND tenant_id=? AND actor_id=? AND scope=?"
                + " AND origin='FLOW' AND enabled=1 AND deleted_at=0 AND revision=? AND lease_key=? AND lease_until>? FOR UPDATE",
                id, tenant, rule.get("actor_id"), rule.get("scope"), rule.get("revision"), lease, System.currentTimeMillis()).isEmpty()) return;
        JsonNode last = trace.get(trace.size() - 1);
        long at = window.capturedAt();
        Long eventId = null;
        if (step.path("alert").asBoolean() && last.path("hit").asBoolean()) {
            long cutoff = at - step.path("reportInterval").asLong() * 1000;
            List<String> recent = jdbc.queryForList("SELECT id FROM vls_cloud_device_event WHERE tenant_id=? AND run_id=?"
                + " AND detected_at>? AND JSON_EXTRACT(detail_json,'$.stepNumber')=?"
                + " AND JSON_EXTRACT(detail_json,'$.flowRevision')=? LIMIT 1", String.class, tenant, id, cutoff, trace.size(), rule.get("revision"));
            if (recent.isEmpty()) {
                Map<String,Object> node = new HashMap<>(rule);
                node.put("model_name", step.path("modelName").asText());
                node.put("provider_id", step.path("providerId").asText());
                node.put("prompt", step.path("prompt").asText());
                node.put("confidence_percent", Math.round(step.path("confidence").asDouble() * 100));
                node.put("trace", trace);
                OpenAiVisionClient.VisionDecision result = new OpenAiVisionClient.VisionDecision();
                result.setConfidence(last.path("confidence").decimalValue());
                result.setReason(last.path("reason").asText());
                eventId = publish(node, camera, window, result);
            }
        }
        String message = "第 " + trace.size() + " 步" + (last.path("hit").asBoolean() ? "命中" : "未命中")
            + " · " + last.path("reason").asText();
        jdbc.update("UPDATE vls_cloud_vision_rule SET state='RUNNING',message=?,last_check=?,"
            + "last_event_id=COALESCE(?,last_event_id),delay_seconds=?,missed_windows=GREATEST(missed_windows,?)"
            + " WHERE id=? AND lease_key=?", StringUtils.left(message, 250), at, eventId,
            Math.max(0L, (System.currentTimeMillis() - at) / 1000L),
            ((Number) rule.getOrDefault("missed_windows", 0)).longValue() + window.missed(), id, lease);
    }

    private Long publish(Map<String,Object> rule, JsonNode camera, VisionWindow window,
                         OpenAiVisionClient.VisionDecision result) throws Exception {
        String tenant = (String)rule.get("tenant_id"), ruleId = (String)rule.get("id"), id = UUID.randomUUID().toString();
        DeviceInfo device = new DeviceInfo();
        device.setTenantId(tenant);
        device.setDeviceId(CloudDeviceEvents.eventDeviceId(camera));
        device.setDeviceName(camera.path("name").asText());
        device.setAddress(camera.path("address").asText(""));
        String image = archive(window.imagePath(), ruleId, id, "original", device.getDeviceId());
        String clip = archive(window.clipPath(), ruleId, id, "video", device.getDeviceId());
        ObjectNode detail = json.createObjectNode().put("source","CLOUD_VISION").put("cameraName", device.getDeviceName())
            .put("modelName", (String)rule.get("model_name")).put("condition", (String)rule.get("prompt"))
            .put("reason", result.getReason()).put("confidence", result.getConfidence()).put("detectedAt", window.capturedAt())
            .put("confidencePercent", ((Number)rule.getOrDefault("confidence_percent", 80)).intValue())
            .put("ruleId", ruleId).put("origin", (String)rule.get("origin")).put("mediaState", "READY");
        if (rule.get("trace") instanceof JsonNode) {
            JsonNode trace = (JsonNode) rule.get("trace");
            detail.put("stepNumber", trace.size()).put("flowRevision", ((Number) rule.get("revision")).intValue())
                .put("flowName", camera.path("flow").path("name").asText())
                .put("kind", trace.get(trace.size() - 1).path("kind").asText()).set("trace", trace);
        }
        ObjectNode ref = detail.putObject("cameraReference");
        for (String field : Arrays.asList("protocol","deviceRowId","deviceId","streamId","channelId"))
            if (camera.hasNonNull(field)) ref.set(field, camera.get(field));
        EventManagement event = new EventManagement();
        event.setId(IdUtil.getSnowflakeNextId());
        event.setMqttMessageId("cloud-ai:" + id);
        event.setDeviceEventId(id);
        event.setEventType(CloudDeviceEvents.VISION_EVENT_TYPE);
        event.setEventDesc(StringUtils.left(rule.get("prompt") + " · " + result.getReason(), 250));
        event.setEventData(detail.toString());
        event.setReportDevice(device.getDeviceId());
        event.setReportLocation(device.getAddress());
        event.setReportTime(new Date(window.capturedAt()));
        event.setMediaId(image);
        event.setReportImg(VlsEventReportApplicationService.mediaReference(image));
        publisher.create(event, device, image);
        publisher.complete(event, device, Collections.singletonList(image), Collections.singletonList(clip));
        jdbc.update("INSERT INTO vls_cloud_device_event(id,tenant_id,run_id,scene_id,event_id,event_sink,camera_key,model_id,"
            + "detected_at,detail_json,original_media_id,annotated_media_id,video_media_id,media_state) VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,'READY')",
            id, tenant, ruleId, ruleId, event.getId(), application.isMultiTenant() ? "VLS" : "LOCAL", camera.path("grantId").asText(),
            String.valueOf(rule.get("provider_id")), window.capturedAt(), detail.toString(), image, image, clip);
        return event.getId();
    }

    private String archive(Path path, String rule, String id, String role, String device) throws Exception {
        try (InputStream in = Files.newInputStream(path)) {
            return store.archive(path, rule, id, role, device, Files.size(path), org.apache.commons.codec.digest.DigestUtils.sha256Hex(in));
        }
    }
}
