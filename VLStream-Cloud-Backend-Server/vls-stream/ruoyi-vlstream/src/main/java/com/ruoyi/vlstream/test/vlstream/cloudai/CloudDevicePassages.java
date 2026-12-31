package com.ruoyi.vlstream.test.vlstream.cloudai;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.ruoyi.common.exception.ServiceException;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.DateTimeException;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

@Service
@RequiredArgsConstructor
public class CloudDevicePassages {
    private static final ZoneId BUSINESS_ZONE = ZoneId.of("Asia/Shanghai");
    private final JdbcTemplate jdbc;
    private final CloudDeviceService service;

    /** A repeated GPU status batch has the same run and sequence numbers. */
    @Transactional(rollbackFor = Exception.class)
    public long ingest(Map<String, Object> run, JsonNode snapshot, JsonNode state) {
        JsonNode crossings = state.path("passages");
        JsonNode coverage = state.path("passageCoverage");
        if (crossings.isMissingNode() && coverage.isMissingNode()) return 0;
        if (!crossings.isArray() || !coverage.isArray() || crossings.size() + coverage.size() > 128)
            throw new ServiceException("通行记录批次无效");
        if (crossings.isEmpty() && coverage.isEmpty()) return 0;
        String tenant = CloudAiService.tenant();
        String scope = snapshot.path("executionScope").asText();
        if (!tenant.equals(run.get("tenant_id")) || !service.executionScope().equals(scope))
            throw new ServiceException("通行记录不属于本次运行环境");
        List<Object[]> rows = new ArrayList<>();
        Set<Long> sequences = new HashSet<>();
        for (JsonNode group : Arrays.asList(crossings, coverage)) {
            for (JsonNode row : group) {
                JsonNode seq = row.path("seq"), at = row.path("detectedAt");
                if (!seq.isIntegralNumber() || !seq.canConvertToLong() || seq.asLong() <= 0 || !sequences.add(seq.asLong())
                        || !at.isIntegralNumber() || !at.canConvertToLong()
                        || at.asLong() < ((Number) run.get("planned_start")).longValue() - 60000
                        || at.asLong() > System.currentTimeMillis() + 60000)
                    throw new ServiceException("通行记录时间或序号无效");
                JsonNode binding = CloudDeviceEvents.member(snapshot.path("rules"), "bindingId", row.path("bindingId").asText());
                JsonNode model = passageModel(binding, snapshot.path("models"), row.path("modelId").asText(""));
                JsonNode rule = model.path("lineCrossing");
                JsonNode target = rule;
                if (row.hasNonNull("zoneId")) {
                    target = CloudPassageRules.zone(rule, row);
                } else if (!rule.has("ax")) {
                    throw new ServiceException("该摄像机本次运行未启用计数线");
                }
                JsonNode id = row.path("classId");
                if (!id.isIntegralNumber() || !id.canConvertToInt() || !target.has("classId")
                        || id.intValue() != target.path("classId").asInt() || !model.path("labels").has(id.asText()))
                    throw new ServiceException("通行类别与运行时的配置不符");
                String kind = "OBSERVED";
                if (group == crossings) {
                    kind = row.path("direction").asText();
                    if (!("IN".equals(kind) || "OUT".equals(kind))) throw new ServiceException("通行方向无效");
                }
                JsonNode camera = CloudDeviceEvents.member(snapshot.path("cameras"), "grantId", binding.path("cameraKey").asText());
                String cameraName = camera.path("name").asText();
                if (cameraName.codePointCount(0, cameraName.length()) > 255)
                    cameraName = cameraName.substring(0, cameraName.offsetByCodePoints(0, 255));
                rows.add(new Object[]{run.get("id"), seq.asLong(), tenant, run.get("actor_id"), scope,
                    binding.path("bindingId").asText(), cameraName, subject(model, id.asText()), kind, at.asLong(),
                    target.path("id").asText(null), target.path("name").asText(null)});
            }
        }
        rows.sort(Comparator.comparingLong(row -> (Long) row[1]));
        jdbc.batchUpdate("INSERT INTO vls_cloud_device_passage(run_id,sequence_no,tenant_id,actor_id,scope,"
            + "binding_id,camera_name,class_name,record_kind,detected_at,zone_id,zone_name) VALUES(?,?,?,?,?,?,?,?,?,?,?,?) "
            + "ON DUPLICATE KEY UPDATE sequence_no=vls_cloud_device_passage.sequence_no", rows);
        return Collections.max(sequences);
    }

    // Old outboxes did not include a model ID. Accept that contract only for root-level geometry.
    static JsonNode passageModel(JsonNode binding, JsonNode weights, String modelId) {
        if (modelId.isEmpty() && binding.hasNonNull("lineCrossing")) return binding;
        for (JsonNode member : binding.path("steps").path(0).path("models")) {
            if (member.hasNonNull("lineCrossing") && modelId.equals(member.path("modelId").asText())) {
                JsonNode weight = CloudDeviceEvents.member(weights, "modelId", modelId);
                ObjectNode selected = member.deepCopy();
                return selected.set("labels", weight.path("labels"));
            }
        }
        throw new ServiceException("通行记录与检测模型不一致");
    }

    // Keep the real binding and zone IDs. The existing daily grouping includes class_name.
    private static String subject(JsonNode model, String category) {
        String name = model.path("labels").path(category).asText();
        if (!model.has("kind")) return name;
        String suffix = " · " + org.apache.commons.lang3.StringUtils.left(model.path("modelName").asText(), 80)
            + " (#" + model.path("modelId").asText() + ")";
        return name.substring(0, name.offsetByCodePoints(0, Math.min(name.codePointCount(0, name.length()), 255 - suffix.length()))) + suffix;
    }

    public Map<String, Object> report(String requestedDay) {
        LocalDate today = LocalDate.now(BUSINESS_ZONE);
        LocalDate day;
        try {
            day = requestedDay == null ? today : LocalDate.parse(requestedDay);
            if (day.getYear() < 1970 || day.getYear() > 9999) throw new DateTimeException("range");
        } catch (DateTimeException error) {
            throw new ServiceException("日期格式应为 yyyy-MM-dd");
        }
        CloudDataScope access = CloudDataScope.current(service.executionScope());
        long start = day.atStartOfDay(BUSINESS_ZONE).toInstant().toEpochMilli();
        long end = day.plusDays(1).atStartOfDay(BUSINESS_ZONE).toInstant().toEpochMilli();
        // A rename must not split a day's totals. The fixed-width timestamp selects the last observed name.
        List<Map<String, Object>> rows = jdbc.queryForList("SELECT binding_id AS bindingId, MAX(camera_name) AS cameraName,"
            + "zone_id AS zoneId,SUBSTRING(MAX(CONCAT(LPAD(detected_at,16,'0'),zone_name)),17) AS zoneName,"
            + "class_name AS className,SUM(record_kind='IN') AS inCount,SUM(record_kind='OUT') AS outCount,"
            + "COUNT(DISTINCT CASE WHEN record_kind='OBSERVED' THEN detected_at DIV 60000 END) AS observedMinutes "
            + "FROM vls_cloud_device_passage WHERE " + access.where() + " AND detected_at>=? AND detected_at<? "
            + "GROUP BY binding_id,class_name,zone_id ORDER BY cameraName,binding_id,zoneName,class_name", access.args(start, end));
        Set<List<String>> observed = new HashSet<>();
        for (Map<String, Object> row : rows) {
            row.put("observed", true);
            observed.add(Arrays.asList(String.valueOf(row.get("bindingId")), String.valueOf(row.get("className")), (String)row.get("zoneId")));
        }
        if (day.equals(today)) {
            List<Map<String, Object>> bindings = jdbc.queryForList("SELECT id,camera_json,rule_json FROM vls_cloud_device_binding "
                + "WHERE " + access.where() + " AND deleted_at=0 AND JSON_CONTAINS_PATH(rule_json,'one','$.lineCrossing','$.steps[0].models[*].lineCrossing') "
                + "ORDER BY id", access.args());
            for (Map<String, Object> binding : bindings) {
                JsonNode rule = service.read(String.valueOf(binding.get("rule_json")));
                if (rule.hasNonNull("lineCrossing")) addUnobserved(binding, rule, observed, rows);
                for (JsonNode model : rule.path("steps").path(0).path("models")) {
                    if (model.hasNonNull("lineCrossing"))
                        addUnobserved(binding, passageModel(rule, rule.path("weights"), model.path("modelId").asText()), observed, rows);
                }
            }
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("day", day.toString());
        result.put("records", rows);
        return result;
    }

    private void addUnobserved(Map<String,Object> binding, JsonNode rule, Set<List<String>> observed,
                               List<Map<String,Object>> rows) {
        JsonNode passage = rule.path("lineCrossing");
        List<JsonNode> targets = new ArrayList<>();
        if (passage.has("ax")) targets.add(passage);
        passage.path("zones").forEach(targets::add);
        String bindingId = String.valueOf(binding.get("id"));
        String cameraName = service.read(String.valueOf(binding.get("camera_json"))).path("name").asText();
        for (JsonNode target : targets) {
            String name = subject(rule, target.path("classId").asText());
            String zoneId = target.path("id").asText(null);
            if (observed.contains(Arrays.asList(bindingId, name, zoneId))) continue;
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("bindingId", bindingId);
            row.put("cameraName", cameraName);
            row.put("className", name);
            row.put("zoneId", zoneId);
            row.put("zoneName", target.path("name").asText(null));
            row.put("observed", false);
            row.put("observedMinutes", 0);
            row.put("inCount", null);
            row.put("outCount", null);
            rows.add(row);
        }
    }
}
