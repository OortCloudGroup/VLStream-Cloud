package com.ruoyi.vlstream.test.vlstream.cloudai;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.ruoyi.common.exception.ServiceException;
import cn.hutool.core.util.IdUtil;
import com.ruoyi.vlstream.test.vlstream.pojo.entity.*;
import com.ruoyi.vlstream.test.vlstream.service.*;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.util.*;

@Service
@RequiredArgsConstructor
public class CloudDeviceEvents {
    private final JdbcTemplate jdbc;
    private final CloudAiService service;
    private final VlsEventReportApplicationService application;
    private final IVlsEventManagementService events;
    private final DeviceMediaUploadService media;
    private final CloudAiReviewPublisher publisher;
    private final LlmReviewTaskService review;

    @Transactional(rollbackFor = Exception.class)
    public void ingest(Map<String,Object> run, JsonNode report, Map<String,String> evidence) {
        String tenant = String.valueOf(run.get("tenant_id")), runId = String.valueOf(run.get("id")), id = report.path("id").asText();
        if (!tenant.equals(CloudAiService.tenant()) || !id.matches("[a-f0-9-]{36}")) throw new ServiceException("检测事件身份无效");
        JsonNode snapshot = service.read(String.valueOf(run.get("snapshot_json")));
        JsonNode camera = member(snapshot.path("cameras"), "grantId", report.path("cameraKey").asText());
        JsonNode binding = member(snapshot.path("rules"), "bindingId", report.path("bindingId").asText());
        boolean flow = binding.has("steps");
        JsonNode step = flow ? verifyFlowReport(binding, (ObjectNode) report) : binding;
        boolean external = flow && !"SMALL".equals(step.path("kind").asText());
        JsonNode model = external ? step : member(snapshot.path("models"), "modelId", report.path("modelId").asText());
        if (!binding.path("cameraKey").equals(report.path("cameraKey"))
                || !step.path(external ? "providerId" : "modelId").equals(report.path("modelId")))
            throw new ServiceException("告警不属于该摄像机的算法配置");
        long detectedAt = report.path("detectedAt").asLong();
        if (detectedAt < ((Number) run.get("planned_start")).longValue() - 60000 || detectedAt > System.currentTimeMillis() + 60000
                || !report.path("detections").isArray() || report.path("detections").size() > 300) throw new ServiceException("检测事件时间或目标数据无效");
        JsonNode geometry = !flow ? binding.path("lineCrossing") : report.path("stepNumber").asInt() == 1
            ? CloudPassageRules.geometry(binding, report.path("trace").path(0).path("modelIndex").asInt())
            : com.fasterxml.jackson.databind.node.MissingNode.getInstance();
        JsonNode zone = external ? null : validateEvidence(geometry, report);
        for (JsonNode detection : report.path("detections")) {
            double score = detection.path("confidence").asDouble(-1);
            if (!Double.isFinite(score) || score < 0 || score > 1 || !model.path("labels").has(detection.path("classId").asText())) throw new ServiceException("检测类别或置信度无效");
            if (flow && (score + 0.00001 < step.path("confidence").asDouble()
                    || !matchesClass(step.path("classes"), detection.path("classId").asInt())))
                throw new ServiceException("目标与当前步骤的告警条件不一致");
            if (flow) verifyArea(step, model.path("labels"), detection);
            if (flow && geometry.isObject()) validateTrigger(geometry, detection);
            else validateZoneAlert(geometry, detection);
        }
        // Serialize ingestion on the durable run, so even expired worker leases cannot duplicate an event.
        jdbc.queryForList("SELECT id FROM vls_cloud_device_run WHERE id=? AND tenant_id=? FOR UPDATE", runId, tenant);
        List<Map<String,Object>> existing = jdbc.queryForList("SELECT * FROM vls_cloud_device_event WHERE id=? FOR UPDATE", id);
        DeviceInfo device = new DeviceInfo(); device.setTenantId(tenant); device.setDeviceId(eventDeviceId(camera));
        device.setDeviceName(camera.path("name").asText()); device.setAddress(camera.path("address").asText(""));
        EventManagement event;
        boolean pending;
        if (existing.isEmpty()) {
            if (!evidence.containsKey("original") || !evidence.containsKey("annotated")) throw new ServiceException("事件截图尚未完成归档");
            event = new EventManagement(); event.setMqttMessageId("cloud-device:" + id); event.setDeviceEventId(id);
            event.setMediaId(evidence.get("annotated")); event.setReportImg(VlsEventReportApplicationService.mediaReference(evidence.get("annotated")));
            String label = external ? "大模型检测" : model.path("labels").path((zone == null ? report.path("detections").get(0) : zone).path("classId").asText()).asText();
            String eventName = zone != null && zone.has("campus") ? CloudCampusRules.valueOf(zone.path("campus").asText()).event : label;
            event.setEventType(eventName.length() > 80 ? eventName.substring(0, 80) : eventName);
            String description = (flow ? binding.path("name").asText() : snapshot.path("sceneName").asText()) + " · " + camera.path("name").asText()
                + (zone == null ? "" : " · " + zone.path("name").asText() + " · " + label)
                + " · " + (flow ? step.path("modelName").asText() : model.path("name").asText());
            event.setEventDesc(description.codePointCount(0, description.length()) > 255
                ? description.substring(0, description.offsetByCodePoints(0, 255)) : description);
            event.setReportDevice(device.getDeviceId()); event.setReportLocation(device.getAddress()); event.setReportTime(new Date(detectedAt));
            ObjectNode data = ((ObjectNode) report).deepCopy(); data.put("source", external ? "CLOUD_VISION" : "CLOUD_DEVICE"); data.put("runId", runId); data.put("sceneId", String.valueOf(run.get("scene_id")));
            ObjectNode cameraReference = data.putObject("cameraReference");
            for (String field : Arrays.asList("protocol", "deviceRowId", "deviceId", "streamId", "channelId", "channelName")) if (camera.hasNonNull(field)) cameraReference.set(field,camera.get(field));
            event.setEventData(data.toString());
            event.setId(IdUtil.getSnowflakeNextId());
            // Resolve the live review switch from the verified binding, never from a GPU report.
            String scope = snapshot.path("executionScope").asText();
            String bindingId = binding.path("bindingId").asText();
            Map<String,Object> setting = Collections.emptyMap();
            if (!flow) {
                String query = "SELECT review_provider_id,review_prompt FROM vls_cloud_device_binding WHERE id=? AND tenant_id=?";
                setting = scope.endsWith(":multi")
                    ? jdbc.queryForMap(query + " AND scope=?", bindingId, tenant, scope)
                    : jdbc.queryForMap(query + " AND actor_id=? AND scope=?", bindingId, tenant, run.get("actor_id"), scope);
            }
            Number provider = (Number) setting.get("review_provider_id");
            Long taskId = null;
            pending = provider != null;
            if (pending) {
                taskId = review.enqueueCloudDevice(event, device, evidence.get("original"), camera.path("deviceId").asText(),
                    binding, report.path("detections"), zone, provider.longValue(), (String) setting.get("review_prompt"));
                if (taskId == null) throw new ServiceException("创建云端复核任务失败");
            } else {
                publisher.create(event, device, evidence.get("original"));
            }
            jdbc.update("INSERT INTO vls_cloud_device_event(id,tenant_id,run_id,scene_id,event_id,event_sink,camera_key,model_id,detected_at,detail_json,original_media_id,annotated_media_id,review_pending,review_task_id) VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?)",
                id, tenant, runId, run.get("scene_id"), event.getId(), application.isMultiTenant() ? "VLS" : "LOCAL", report.path("cameraKey").asText(), report.path("modelId").asText(), detectedAt, report.toString(), evidence.get("original"), evidence.get("annotated"), pending, taskId);
        } else {
            Map<String,Object> before = existing.get(0);
            if (!tenant.equals(before.get("tenant_id")) || !runId.equals(before.get("run_id")) || !report.path("cameraKey").asText().equals(before.get("camera_key")) || !report.path("modelId").asText().equals(before.get("model_id"))) throw new ServiceException("重复事件身份不一致");
            if (!"PENDING".equals(before.get("media_state"))) return;
            long eventId = ((Number) before.get("event_id")).longValue();
            if (application.isMultiTenant() != "VLS".equals(before.get("event_sink"))) throw new ServiceException("事件所属的租户运行模式已改变");
            pending = CloudAiReviewPublisher.pending(before);
            if (application.isMultiTenant() && !pending) event = events.getById(eventId);
            else { event = new EventManagement(); event.setId(eventId); }
        }
        String state = report.path("mediaState").asText("PENDING");
        if (!Arrays.asList("READY", "PARTIAL", "FAILED").contains(state)) return;
        if (!"FAILED".equals(state) && !evidence.containsKey("video")) throw new ServiceException("告警录像尚未完成归档");
        jdbc.update("UPDATE vls_cloud_device_event SET media_state=?,video_media_id=?,detail_json=? WHERE id=? AND tenant_id=?", state, evidence.get("video"), report.toString(), id, tenant);
        List<String> images = Arrays.asList(evidence.get("annotated"), evidence.get("original"));
        List<String> videos = evidence.containsKey("video") ? Collections.singletonList(evidence.get("video")) : Collections.emptyList();
        if (!pending && event != null) publisher.complete(event, device, images, videos);
    }

    private static boolean matchesClass(JsonNode classes, int id) {
        for (JsonNode allowed : classes) if (id == allowed.asInt()) return true;
        return classes.isEmpty();
    }

    static void verifyArea(JsonNode step, JsonNode labels, JsonNode detection) {
        if (!CloudModelCatalog.segmentation(step.path("annotationType").asText())) return;
        double ratio = detection.path("areaRatio").asDouble(-1);
        String name = labels.path(detection.path("classId").asText()).asText().trim()
            .replaceAll("^_+|_+$", "").toLowerCase(java.util.Locale.ROOT);
        if (!detection.path("areaRatio").isNumber() || !Double.isFinite(ratio) || ratio <= 0 || ratio > 1
                || ratio + 1e-8 < step.path("minAreaRatio").asDouble(.01)
                || step.path("classes").isEmpty() && java.util.Arrays.asList("background", "bg", "背景", "背景类", "背景区域", "背景类别").contains(name))
            throw new ServiceException("分割结果不符合当前步骤的类别或画面占比要求");
    }

    static JsonNode verifyFlowReport(JsonNode rule, ObjectNode report) {
        int number = report.path("stepNumber").asInt(-1);
        JsonNode step = rule.path("steps").path(number - 1);
        if (number < 1 || !step.path("alert").asBoolean()
                || rule.path("revision").asInt(-1) != report.path("flowRevision").asInt(-2)
                || !step.path("kind").equals(report.path("kind"))
                || report.has("observation") && (number != 1 || !CloudPassageRules.tracked(rule)))
            throw new ServiceException("无效的流程告警节点");
        JsonNode trace = CloudFlowRelay.trace(rule, report.path("trace"), number);
        JsonNode last = trace.get(number - 1);
        step = FlowNode.member(step, last.path("modelIndex").asInt(0));
        boolean vision = !"SMALL".equals(step.path("kind").asText());
        if (!last.path("hit").asBoolean() || (vision || report.has("observation")) != report.path("detections").isEmpty())
            throw new ServiceException("流程告警与命中结果不符");
        report.set("trace", trace);
        report.put("flowName", rule.path("name").asText()).put("modelName", step.path("modelName").asText())
            .put("reason", last.path("reason").asText()).put("confidence", last.path("confidence").asDouble())
            .put("confidencePercent", Math.round(step.path("confidence").asDouble() * 100))
            .put("source", vision ? "CLOUD_VISION" : "CLOUD_DEVICE");
        if (vision) report.put("condition", step.path("prompt").asText());
        else report.put("annotationType", step.path("annotationType").asText("object_detection"));
        return step;
    }

    // Empty-zone and scene-change evidence contain no fabricated person boxes or confidence scores.
    static JsonNode validateEvidence(JsonNode rule, JsonNode report) {
        JsonNode targets = report.path("detections");
        boolean observation = report.has("observation");
        if (targets.isEmpty() != observation) throw new ServiceException("检测目标与区域观测不符");
        JsonNode first = observation ? report.path("observation") : targets.get(0);
        if (!observation && !first.hasNonNull("zoneId")) {
            for (JsonNode target : targets) if (target.hasNonNull("zoneId")) throw new ServiceException("不能混合多个区域的证据");
            return null;
        }
        JsonNode zone = CloudPassageRules.zone(rule, first);
        String mode = zone.path("campusMode").asText();
        if (observation != ("absence".equals(mode) || "change".equals(mode)))
            throw new ServiceException("该规则不接受此类区域证据");
        if (observation) {
            validateZoneAlert(rule, first);
            if (!mode.equals(first.path("mode").asText()) || first.path("durationMs").asLong(-1) < zone.path("loiteringTime").asLong() * 1000)
                throw new ServiceException("未达到区域观测条件");
        }
        for (JsonNode target : targets) {
            if (!first.path("zoneId").equals(target.path("zoneId"))) throw new ServiceException("不能混合多个区域的证据");
        }
        if ("crowd".equals(mode) && targets.size() < zone.path("minPeople").asInt())
            throw new ServiceException("未达到区域人数阈值");
        return zone;
    }

    static void validateTrigger(JsonNode rule, JsonNode target) {
        if (target.hasNonNull("zoneId")) {
            validateZoneAlert(rule, target);
            return;
        }
        String direction = target.path("direction").asText();
        if (!rule.has("ax") || !rule.path("classId").equals(target.path("classId")) || target.has("zoneName")
                || !("IN".equals(direction) || "OUT".equals(direction)))
            throw new ServiceException("过线目标与规则不符");
    }

    static void validateZoneAlert(JsonNode rule, JsonNode detection) {
        if (!detection.hasNonNull("zoneId")) {
            if (detection.hasNonNull("zoneName") || rule.isObject() && !rule.path("keepAlerts").asBoolean())
                throw new ServiceException("检测告警缺少有效区域");
            return;
        }
        JsonNode zone = CloudPassageRules.zone(rule, detection);
        if (!zone.path("alerts").asBoolean() || !zone.path("name").equals(detection.path("zoneName"))
                || !zone.path("classId").equals(detection.path("classId"))) {
            throw new ServiceException("区域告警与本次运行的通行规则不符");
        }
    }

    static final String LEGACY_VISION_EVENT_TYPE = "大模型直检";
    static final String VISION_EVENT_TYPE = "大模型检测";

    static Object normalizeEventType(Object value) {
        if (value == null) return null;
        return LEGACY_VISION_EVENT_TYPE.equals(String.valueOf(value).trim()) ? VISION_EVENT_TYPE : value;
    }

    static boolean matchesVisionSearch(String query) {
        if (query == null) return false;
        String term = query.trim();
        if (term.isEmpty()) return false;
        String lower = term.toLowerCase(Locale.ROOT);
        return term.contains(VISION_EVENT_TYPE) || term.contains(LEGACY_VISION_EVENT_TYPE)
            || "大模型".equals(term) || lower.contains("llm detection");
    }

    public Map<String,Object> page(int page, int size, String search, String detectionClass, boolean canReview) {
        CloudAiService.actor(); size = Math.max(1, Math.min(100,size));
        CloudDataScope access = CloudDataScope.current(service.executionScope());
        List<Object> args = new ArrayList<>(Arrays.asList(eventArgs(access)));
        String where = visibleWhere(access, canReview);
        if (search != null && !search.trim().isEmpty()) {
            // Native columns and JSON text have different collations on upgraded tenants.
            String trimmed = search.trim();
            StringJoiner match = new StringJoiner(" OR ", " AND (", ")");
            for (String field : Arrays.asList(EVENT_TYPE, DESCRIPTION, DEVICE,
                    "JSON_UNQUOTE(JSON_EXTRACT(c.detail_json,'$.cameraName'))",
                    "JSON_UNQUOTE(JSON_EXTRACT(c.detail_json,'$.detections[*].zoneName'))",
                    "JSON_UNQUOTE(JSON_EXTRACT(c.detail_json,'$.observation.zoneName'))")) {
                match.add(field + " COLLATE utf8mb4_general_ci LIKE ?");
                args.add("%" + trimmed + "%");
            }
            if (matchesVisionSearch(trimmed)) {
                match.add("JSON_UNQUOTE(JSON_EXTRACT(c.detail_json,'$.source')) = ?");
                args.add("CLOUD_VISION");
            }
            if (detectionClass != null && !detectionClass.trim().isEmpty()) {
                match.add(EVENT_TYPE + " COLLATE utf8mb4_general_ci = ?");
                args.add(detectionClass.trim());
            }
            where += match.toString();
        }
        Long total = jdbc.queryForObject("SELECT COUNT(*)" + from() + where, Long.class, args.toArray());
        args.add(size); args.add((Math.max(1,page)-1L)*size);
        List<Map<String,Object>> rows = jdbc.queryForList(select() + where + " ORDER BY c.detected_at DESC,c.id DESC LIMIT ? OFFSET ?", args.toArray());
        for (Map<String,Object> row : rows) decorate(row, false, canReview);
        Map<String,Object> result = new LinkedHashMap<>(); result.put("records",rows); result.put("total",total); return result;
    }
    public Map<String,Object> detail(Long eventId, boolean canReview) {
        CloudDataScope access = CloudDataScope.current(service.executionScope());
        List<Map<String,Object>> rows = jdbc.queryForList(select() + visibleWhere(access, canReview) + " AND c.event_id=?", eventArgs(access, eventId));
        if (rows.isEmpty()) throw new ServiceException("云端事件不存在或无权访问", 403);
        return decorate(rows.get(0), true, canReview);
    }

    /** Fetch only a summary. Evidence URLs are signed on demand by detail(), with a fresh access check. */
    public Map<String,Object> latest(String ruleId, boolean vision, boolean canReview) {
        CloudDataScope access = CloudDataScope.current(service.executionScope());
        String table = vision ? "vls_cloud_vision_rule" : "vls_cloud_device_binding";
        List<String> owned = jdbc.queryForList("SELECT id FROM " + table + " WHERE id=? AND " + access.where() + " AND deleted_at=0",
            String.class, access.forId(ruleId));
        if (owned.isEmpty() || (vision && !canReview)) throw new ServiceException("配置不存在或无权查看", 403);

        // A camera may run many independent rules. A GPU assignment or grant can change across runs.
        String match = vision ? " AND c.run_id=?" : " AND JSON_UNQUOTE(JSON_EXTRACT(c.detail_json,'$.bindingId'))=?";
        List<Map<String,Object>> rows = jdbc.queryForList("SELECT CAST(c.event_id AS CHAR) AS eventId,"
            + "c.detected_at AS detectedAt," + EVENT_TYPE + " AS eventType,c.review_pending"
            + (canReview ? ",t.review_status AS reviewStatus" : "")
            + from() + visibleWhere(access, canReview) + match + " ORDER BY c.detected_at DESC,c.id DESC LIMIT 1",
            eventArgs(access, owned.get(0)));
        if (rows.isEmpty()) return Collections.emptyMap();
        Map<String,Object> row = rows.get(0);
        row.put("eventType", normalizeEventType(row.get("eventType")));
        row.put("reviewPending", CloudAiReviewPublisher.pending(row));
        row.remove("review_pending");
        return row;
    }

    public Map<String, Object> calibration(String bindingId, String scope) {
        CloudDataScope access = CloudDataScope.current(scope);
        List<String> bindings = jdbc.queryForList("SELECT id FROM vls_cloud_device_binding "
            + "WHERE id=? AND " + access.where() + " AND deleted_at=0", String.class, access.forId(bindingId));
        if (bindings.isEmpty()) throw new ServiceException("配置不存在或无权读取标定画面", 403);
        List<Map<String,Object>> rows = jdbc.queryForList("SELECT c.original_media_id,c.detected_at" + from() + visibleWhere(access, false)
            + " AND c.original_media_id IS NOT NULL AND JSON_UNQUOTE(JSON_EXTRACT(c.detail_json,'$.bindingId'))=?"
            + " ORDER BY c.detected_at DESC LIMIT 1", eventArgs(access, bindingId));
        if (rows.isEmpty()) return Collections.emptyMap();
        Map<String,Object> row = rows.get(0), result = new LinkedHashMap<>();
        result.put("url", media.getPrivateViewUrl(String.valueOf(row.get("original_media_id")), 300));
        result.put("detectedAt", row.get("detected_at"));
        return result;
    }

    private String from() {
        return " FROM vls_cloud_device_event c"
            + " LEFT JOIN vls_cloud_device_run cr ON cr.id=c.run_id AND cr.tenant_id=c.tenant_id"
            + " LEFT JOIN vls_cloud_vision_rule vr ON vr.id=c.run_id AND vr.tenant_id=c.tenant_id AND cr.id IS NULL"
            + " LEFT JOIN vls_llm_review_task t ON t.id=c.review_task_id AND BINARY t.tenant_id=BINARY c.tenant_id"
            + " LEFT JOIN vls_event_management e ON c.event_sink='VLS' AND e.id=c.event_id AND e.tenant_id=c.tenant_id"
            + " LEFT JOIN oort_task_event l ON c.event_sink='LOCAL' AND l.id=CAST(c.event_id AS CHAR) COLLATE utf8mb4_general_ci AND l.no=0 AND l.tenant_id=c.tenant_id";
    }
    private static Object[] eventArgs(CloudDataScope access, Object... tail) {
        List<Object> args = new ArrayList<>(Arrays.asList(access.tenant, access.scope));
        if (!access.shared) args.add(access.actor);
        Collections.addAll(args, tail);
        return args.toArray();
    }

    private String visibleWhere(CloudDataScope access, boolean canReview) {
        return " WHERE c.tenant_id=? AND COALESCE(JSON_UNQUOTE(JSON_EXTRACT(cr.snapshot_json,'$.executionScope')) COLLATE utf8mb4_bin,vr.scope)=?"
            + (access.shared ? "" : " AND COALESCE(cr.actor_id,vr.actor_id)=?")
            + " AND c.event_sink='" + (application.isMultiTenant() ? "VLS" : "LOCAL")
            + "' AND ((c.review_pending=0 AND ((c.event_sink='VLS' AND e.is_deleted=0) OR (c.event_sink='LOCAL' AND l.deleted_at=0)))"
            + (canReview ? " OR (c.review_pending=1 AND t.id IS NOT NULL)" : "") + ")";
    }
    private static final String EVENT_TYPE =
        "COALESCE(e.event_type,l.item,JSON_UNQUOTE(JSON_EXTRACT(t.event_payload_json,'$.eventType')))";
    private static final String DESCRIPTION =
        "COALESCE(e.event_desc,JSON_UNQUOTE(JSON_EXTRACT(l.data,'$.describe')),JSON_UNQUOTE(JSON_EXTRACT(t.event_payload_json,'$.description')))";
    private static final String DEVICE = "COALESCE(e.report_device,l.device_id,t.device_id)";

    private String select() {
        return "SELECT c.*,CAST(c.event_id AS CHAR) AS eventId,t.review_status AS reviewStatus,"
            + EVENT_TYPE + " event_type," + DESCRIPTION + " event_desc," + DEVICE + " report_device,"
            + "CASE WHEN c.review_pending=1 THEN NULL WHEN c.event_sink='LOCAL' THEN IF(l.status=1,'completed','processing') "
            + "ELSE e.event_status END event_status,"
            + "COALESCE(e.report_location,JSON_UNQUOTE(JSON_EXTRACT(l.data,'$.point.address'))) report_location,e.handle_result"
            + from();
    }
    private Map<String,Object> decorate(Map<String,Object> row, boolean detail, boolean canReview) {
        Object taskId = row.remove("review_task_id");
        if (canReview && taskId != null) row.put("reviewTaskId", taskId.toString());
        if (!canReview) row.remove("reviewStatus");
        row.put("event_type", normalizeEventType(row.get("event_type")));
        row.put("reviewPending", CloudAiReviewPublisher.pending(row));
        row.remove("review_pending");
        row.put("detail", service.read(String.valueOf(row.remove("detail_json")))); row.remove("tenant_id"); row.remove("event_id");
        Map<String,String> urls = new LinkedHashMap<>();
        for (String role : detail ? Arrays.asList("original", "annotated", "video") : Collections.singletonList("annotated")) {
            Object id = row.get(role + "_media_id");
            if (id != null) { try { urls.put(role, media.getPrivateViewUrl(String.valueOf(id),300)); } catch (RuntimeException error) { urls.put(role, null); } }
        }
        row.put("media", urls); return row;
    }
    static JsonNode member(JsonNode array, String key, String value) {
        for (JsonNode item : array) if (value.equals(item.path(key).asText())) return item;
        throw new ServiceException("检测事件不属于本次冻结的摄像机和模型");
    }
    public static String eventDeviceId(JsonNode camera) {
        // Native channel identities can exceed the legacy event table's 40-character key.
        // Keep the stable device reference here; retain the full channel identity in evidence metadata.
        String protocol=camera.path("protocol").asText(), row=camera.path("deviceRowId").asText();
        if (!"VLSTREAM".equals(protocol) && protocol.matches("ONVIF|RTSP|CUSTOM|ISUP|EHOME|GB28181|DAHUA") && row.matches("[0-9]{1,20}")) return protocol+":"+row;
        String id=camera.path("deviceId").asText();
        if (id.isEmpty() || id.codePointCount(0,id.length())>40) throw new ServiceException("摄像机事件关联编号无效");
        return id;
    }
}
